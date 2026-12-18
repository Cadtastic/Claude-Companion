package dev.companion.data.tools

import dev.companion.domain.model.McpTool
import dev.companion.domain.model.ToolError
import dev.companion.domain.model.ToolListing
import dev.companion.domain.model.ToolResult
import dev.companion.domain.model.ToolServer
import dev.companion.domain.port.ToolServerClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

/**
 * MCP client for the Streamable HTTP transport (ADR-0016), written for the
 * launcher's narrow needs: list tools and call them.
 *
 * - Speaks revision 2026-07-28 (per-request `_meta` and headers, no sessions)
 *   first. A server that answers with anything other than a modern MCP error
 *   is treated as a handshake-era server (2025-11-25 and earlier): the client
 *   sends `initialize`, keeps any `Mcp-Session-Id`, and remembers the era per
 *   URL, as the spec's backward compatibility section describes.
 * - HTTPS only. Redirects are never followed, so the bearer token cannot be
 *   sent anywhere the person did not type.
 * - Responses may be one JSON object or an SSE stream; both are read, with a
 *   size cap so a wrong URL cannot exhaust memory on the R1.
 * - Never throws for server or network failures.
 */
public class StreamableHttpToolServerClient(
    client: OkHttpClient = OkHttpClient(),
    private val clientVersion: String = "1",
    private val maxBodyBytes: Long = DEFAULT_MAX_BODY_BYTES,
) : ToolServerClient {
    private val http: OkHttpClient =
        client
            .newBuilder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()

    private val json = Json { ignoreUnknownKeys = true }
    private val ids = AtomicLong(0)
    private val mutex = Mutex()
    private val eras = mutableMapOf<String, Era>()

    private sealed interface Era {
        data object Modern : Era

        data class Legacy(val version: String, val sessionId: String?) : Era
    }

    override suspend fun listTools(server: ToolServer): ToolListing {
        val url = secureUrl(server.url) ?: return ToolListing.Failed(ToolError.INSECURE_URL)
        val tools = mutableListOf<McpTool>()
        var cursor: String? = null
        repeat(MAX_LIST_PAGES) {
            val params = buildJsonObject { cursor?.let { put("cursor", it) } }
            when (val outcome = request(url, server.token, "tools/list", params)) {
                is Outcome.Failed -> return ToolListing.Failed(outcome.error, outcome.detail)
                is Outcome.RpcError ->
                    return if (outcome.code == METHOD_NOT_FOUND) {
                        ToolListing.Listed(emptyList())
                    } else {
                        ToolListing.Failed(ToolError.PROTOCOL, outcome.message)
                    }
                is Outcome.Result -> {
                    val page =
                        outcome.result["tools"] as? JsonArray
                            ?: return ToolListing.Failed(ToolError.PROTOCOL, "no tools")
                    page.mapNotNullTo(tools) { (it as? JsonObject)?.let(::parseTool) }
                    cursor = (outcome.result["nextCursor"] as? JsonPrimitive)?.contentOrNull
                    if (cursor.isNullOrEmpty() ||
                        tools.size >= MAX_TOOLS
                    ) {
                        return ToolListing.Listed(tools.take(MAX_TOOLS))
                    }
                }
            }
        }
        return ToolListing.Listed(tools.take(MAX_TOOLS))
    }

    override suspend fun callTool(server: ToolServer, tool: McpTool, argumentsJson: String): ToolResult {
        val url = secureUrl(server.url) ?: return ToolResult(message(ToolError.INSECURE_URL), isError = true)
        val arguments =
            try {
                json.parseToJsonElement(argumentsJson.ifBlank { "{}" }) as? JsonObject
            } catch (_: SerializationException) {
                null
            } ?: return ToolResult("The tool input was not a JSON object.", isError = true)
        val schema = parseObject(tool.inputSchemaJson) ?: JsonObject(emptyMap())
        val paramHeaders = McpHeaders.params(schema)?.let { McpHeaders.values(it, arguments) }.orEmpty()
        val params =
            buildJsonObject {
                put("name", tool.name)
                put("arguments", arguments)
            }
        val headers = mapOf("Mcp-Name" to McpHeaders.encode(tool.name)) + paramHeaders
        return when (val outcome = request(url, server.token, "tools/call", params, headers)) {
            is Outcome.Failed -> ToolResult(message(outcome.error), isError = true)
            is Outcome.RpcError -> ToolResult("The tool server returned an error: ${outcome.message}", isError = true)
            is Outcome.Result -> toResult(outcome.result)
        }
    }

    // ---- JSON-RPC over Streamable HTTP ----

    private sealed interface Outcome {
        data class Result(val result: JsonObject) : Outcome

        data class RpcError(val code: Int?, val message: String, val data: JsonElement?, val status: Int) : Outcome

        data class Failed(val error: ToolError, val detail: String? = null) : Outcome
    }

    /** Sends one request in the server's era, finding the era first when it is not known yet. */
    private suspend fun request(
        url: String,
        token: String?,
        method: String,
        params: JsonObject,
        headers: Map<String, String> = emptyMap(),
    ): Outcome {
        when (val era = mutex.withLock { eras[url] }) {
            Era.Modern -> return modern(url, token, method, params, headers)
            is Era.Legacy -> {
                val outcome = legacy(url, token, era, method, params, headers)
                // A 404 on a session means the server forgot it: start a new one once.
                if (era.sessionId != null && outcome is Outcome.Failed && outcome.detail == SESSION_GONE) {
                    val fresh = initialize(url, token) ?: return Outcome.Failed(ToolError.PROTOCOL, "initialize failed")
                    return legacy(url, token, fresh, method, params, headers)
                }
                return outcome
            }
            null -> Unit
        }
        val outcome = modern(url, token, method, params, headers)
        if (outcome !is Outcome.RpcError || outcome.isModernError()) {
            if (outcome !is Outcome.Failed) mutex.withLock { eras[url] = Era.Modern }
            return outcome
        }
        if (outcome.status !in FALLBACK_STATUSES && method != "tools/list") return outcome
        val legacy = initialize(url, token) ?: return outcome
        return legacy(url, token, legacy, method, params, headers)
    }

    private suspend fun modern(
        url: String,
        token: String?,
        method: String,
        params: JsonObject,
        headers: Map<String, String>,
    ): Outcome {
        val meta =
            buildJsonObject {
                put("io.modelcontextprotocol/protocolVersion", MODERN_VERSION)
                putJsonObject("io.modelcontextprotocol/clientInfo") {
                    put("name", CLIENT_NAME)
                    put("version", clientVersion)
                }
                putJsonObject("io.modelcontextprotocol/clientCapabilities") {}
            }
        val withMeta = JsonObject(params + ("_meta" to meta))
        val allHeaders = headers + mapOf("MCP-Protocol-Version" to MODERN_VERSION, "Mcp-Method" to method)
        return post(url, token, rpc(method, withMeta), allHeaders)
    }

    private suspend fun legacy(
        url: String,
        token: String?,
        era: Era.Legacy,
        method: String,
        params: JsonObject,
        headers: Map<String, String>,
    ): Outcome {
        val allHeaders = headers + legacyHeaders(era)
        val outcome = post(url, token, rpc(method, params), allHeaders)
        if (outcome is Outcome.RpcError && outcome.status == HTTP_NOT_FOUND && era.sessionId != null) {
            return Outcome.Failed(ToolError.PROTOCOL, SESSION_GONE)
        }
        return outcome
    }

    /** The handshake of revisions up to 2025-11-25. Returns the era to use, or null when the server refused. */
    private suspend fun initialize(url: String, token: String?): Era.Legacy? {
        val params =
            buildJsonObject {
                put("protocolVersion", LEGACY_VERSION)
                putJsonObject("capabilities") {}
                putJsonObject("clientInfo") {
                    put("name", CLIENT_NAME)
                    put("version", clientVersion)
                }
            }
        val session = arrayOfNulls<String>(1)
        val outcome =
            post(url, token, rpc("initialize", params), mapOf("MCP-Protocol-Version" to LEGACY_VERSION)) { response ->
                session[0] = response.header("Mcp-Session-Id")?.takeIf { it.isNotBlank() }
            }
        val result = (outcome as? Outcome.Result)?.result ?: return null
        val version = (result["protocolVersion"] as? JsonPrimitive)?.contentOrNull ?: LEGACY_VERSION
        val era = Era.Legacy(version, session[0])
        // Required by the handshake; a server that does not acknowledge it still gets used.
        post(url, token, notification("notifications/initialized"), legacyHeaders(era))
        mutex.withLock { eras[url] = era }
        return era
    }

    private fun legacyHeaders(era: Era.Legacy): Map<String, String> = buildMap {
        put("MCP-Protocol-Version", era.version)
        era.sessionId?.let { put("Mcp-Session-Id", it) }
    }

    private fun rpc(method: String, params: JsonObject): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", ids.incrementAndGet())
        put("method", method)
        put("params", params)
    }

    private fun notification(method: String): JsonObject = buildJsonObject {
        put("jsonrpc", "2.0")
        put("method", method)
    }

    private suspend fun post(
        url: String,
        token: String?,
        body: JsonObject,
        headers: Map<String, String>,
        inspect: (Response) -> Unit = {},
    ): Outcome {
        val builder =
            Request
                .Builder()
                .url(url)
                .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
                .header("Accept", "application/json, text/event-stream")
        val call =
            try {
                headers.forEach { (name, value) -> builder.header(name, value) }
                token?.takeIf { it.isNotBlank() }?.let { builder.header("Authorization", "Bearer $it") }
                http.newCall(builder.build())
            } catch (_: IllegalArgumentException) {
                return Outcome.Failed(ToolError.PROTOCOL, "invalid header")
            }
        val id = (body["id"] as? JsonPrimitive)?.contentOrNull
        // enqueue + invokeOnCancellation: a new PTT press or a timeout aborts the socket at once,
        // instead of waiting out a blocking execute() for up to the call timeout.
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(
                object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        continuation.resume(Outcome.Failed(ToolError.NETWORK))
                    }

                    override fun onResponse(call: Call, response: Response) {
                        val outcome =
                            try {
                                response.use {
                                    inspect(it)
                                    read(it, id)
                                }
                            } catch (_: IOException) {
                                Outcome.Failed(ToolError.NETWORK)
                            } catch (e: RuntimeException) {
                                Outcome.Failed(ToolError.PROTOCOL, e.javaClass.simpleName)
                            }
                        continuation.resume(outcome)
                    }
                },
            )
        }
    }

    private fun read(response: Response, id: String?): Outcome {
        when (response.code) {
            HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> return Outcome.Failed(ToolError.UNAUTHORIZED)
            in 300..399 -> return Outcome.Failed(ToolError.REDIRECTED)
            HTTP_ACCEPTED -> return Outcome.Result(JsonObject(emptyMap()))
            in 500..599 -> return Outcome.Failed(ToolError.NETWORK, "HTTP ${response.code}")
        }
        val source = response.body?.source() ?: return Outcome.Failed(ToolError.PROTOCOL, "empty body")
        val contentType = response.header("Content-Type").orEmpty().lowercase()
        val message =
            if (contentType.startsWith("text/event-stream")) {
                try {
                    readSse(source, id)
                } catch (_: ResponseTooLarge) {
                    return Outcome.Failed(ToolError.PROTOCOL, "response too large")
                }
            } else {
                // request() returns true when more than the cap is available: the body is too big.
                if (source.request(maxBodyBytes + 1)) return Outcome.Failed(ToolError.PROTOCOL, "response too large")
                parseObject(source.buffer.readUtf8())
            }
        if (message == null) {
            return if (response.isSuccessful) {
                Outcome.Failed(ToolError.PROTOCOL, "no JSON-RPC response")
            } else {
                Outcome.RpcError(null, "HTTP ${response.code}", null, response.code)
            }
        }
        (message["error"] as? JsonObject)?.let { error ->
            return Outcome.RpcError(
                code = (error["code"] as? JsonPrimitive)?.intOrNull,
                message = (error["message"] as? JsonPrimitive)?.contentOrNull ?: "error",
                data = error["data"],
                status = response.code,
            )
        }
        if (!response.isSuccessful) return Outcome.RpcError(null, "HTTP ${response.code}", null, response.code)
        val result = message["result"] as? JsonObject ?: return Outcome.Failed(ToolError.PROTOCOL, "no result")
        return Outcome.Result(result)
    }

    /** Reads SSE events until the response to [id] arrives; notifications before it are skipped. */
    private fun readSse(source: okio.BufferedSource, id: String?): JsonObject? {
        var read = 0L
        val data = StringBuilder()
        while (true) {
            if (source.exhausted()) break
            // Look for the line end within what is left of the budget, so a stream with no
            // newlines can never make us buffer more than the cap.
            val budget = maxBodyBytes - read
            val newline = source.indexOf(NEWLINE, 0, budget)
            val line =
                when {
                    newline >= 0 -> {
                        read += newline + 1
                        source.readUtf8Line() ?: break
                    }
                    source.buffer.size >= budget -> throw ResponseTooLarge()
                    else -> {
                        read += source.buffer.size
                        source.readUtf8()
                    }
                }
            when {
                line.isEmpty() -> {
                    val event = parseObject(data.toString())
                    data.clear()
                    if (event != null && event.isResponseTo(id)) return event
                }
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").removePrefix(" "))
                }
                else -> Unit // comments, event names, ids and retry hints
            }
        }
        return parseObject(data.toString())?.takeIf { it.isResponseTo(id) }
    }

    private class ResponseTooLarge : IOException("response too large")

    private fun JsonObject.isResponseTo(id: String?): Boolean =
        ("result" in this || "error" in this) && (id == null || (this["id"] as? JsonPrimitive)?.contentOrNull == id)

    private fun Outcome.RpcError.isModernError(): Boolean =
        code in MODERN_ERROR_CODES || (code == METHOD_NOT_FOUND && status == HTTP_NOT_FOUND)

    private fun parseObject(text: String): JsonObject? = try {
        text.takeIf { it.isNotBlank() }?.let { json.parseToJsonElement(it) as? JsonObject }
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    // ---- tools ----

    private fun parseTool(obj: JsonObject): McpTool? {
        val name = (obj["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val schema = obj["inputSchema"] as? JsonObject ?: JsonObject(mapOf("type" to JsonPrimitive("object")))
        // Tools with broken header annotations must be dropped (Streamable HTTP, 2026-07-28).
        if (McpHeaders.params(schema) == null) return null
        val annotations = obj["annotations"] as? JsonObject
        return McpTool(
            name = name,
            title =
            (obj["title"] as? JsonPrimitive)?.contentOrNull
                ?: (annotations?.get("title") as? JsonPrimitive)?.contentOrNull,
            description = (obj["description"] as? JsonPrimitive)?.contentOrNull.orEmpty(),
            inputSchemaJson = schema.toString(),
            readOnlyHint = (annotations?.get("readOnlyHint") as? JsonPrimitive)?.booleanOrNull ?: false,
            destructiveHint = (annotations?.get("destructiveHint") as? JsonPrimitive)?.booleanOrNull ?: true,
        )
    }

    /** Text for Claude from an MCP `CallToolResult`. Images and other media are named, not sent. */
    private fun toResult(result: JsonObject): ToolResult {
        if ("inputRequests" in result) {
            return ToolResult("The tool needs more input than the device can give.", isError = true)
        }
        val isError = (result["isError"] as? JsonPrimitive)?.booleanOrNull ?: false
        val parts =
            (result["content"] as? JsonArray).orEmpty().mapNotNull { item ->
                val block = item as? JsonObject ?: return@mapNotNull null
                when ((block["type"] as? JsonPrimitive)?.contentOrNull) {
                    "text" -> (block["text"] as? JsonPrimitive)?.contentOrNull
                    "image" -> "[image]"
                    "audio" -> "[audio]"
                    "resource_link" -> "[link: ${(block["uri"] as? JsonPrimitive)?.contentOrNull.orEmpty()}]"
                    "resource" -> {
                        val resource = block["resource"]?.jsonObject
                        (resource?.get("text") as? JsonPrimitive)?.contentOrNull
                            ?: "[resource: ${(resource?.get("uri") as? JsonPrimitive)?.contentOrNull.orEmpty()}]"
                    }
                    else -> null
                }
            }
        val text =
            parts.joinToString("\n").ifEmpty {
                result["structuredContent"]?.toString().orEmpty()
            }
        return ToolResult(text, isError)
    }

    private fun message(error: ToolError): String = when (error) {
        ToolError.INSECURE_URL -> "The tool server URL is not https."
        ToolError.UNAUTHORIZED -> "The tool server refused the token."
        ToolError.NETWORK -> "The tool server could not be reached."
        ToolError.PROTOCOL -> "The tool server sent an answer the device could not read."
        ToolError.REDIRECTED -> "The tool server redirected; redirects are not followed."
    }

    public companion object {
        public const val MODERN_VERSION: String = "2026-07-28"
        public const val LEGACY_VERSION: String = "2025-11-25"
        public const val DEFAULT_MAX_BODY_BYTES: Long = 2L * 1024 * 1024
        private const val CLIENT_NAME = "companion"
        private const val MAX_LIST_PAGES = 10
        private const val MAX_TOOLS = 128
        private const val CONNECT_TIMEOUT_SECONDS = 10L
        private const val READ_TIMEOUT_SECONDS = 30L
        private const val CALL_TIMEOUT_SECONDS = 60L
        private const val METHOD_NOT_FOUND = -32601
        private val MODERN_ERROR_CODES = -32029..-32020
        private const val HTTP_ACCEPTED = 202
        private const val HTTP_UNAUTHORIZED = 401
        private const val HTTP_FORBIDDEN = 403
        private const val HTTP_NOT_FOUND = 404
        private val FALLBACK_STATUSES = setOf(400, 404, 405)
        private const val SESSION_GONE = "session expired"
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private const val NEWLINE: Byte = 0x0A

        /** True when [a] and [b] are both secure and share scheme, host and port, so a saved token may follow. */
        public fun sameOrigin(a: String, b: String): Boolean {
            val first = origin(a) ?: return false
            return first == origin(b)
        }

        private fun origin(url: String): Triple<String, String, Int>? = try {
            secureUrl(url)?.let { URI(it.trim()) }?.let { uri ->
                Triple(
                    uri.scheme.lowercase(),
                    uri.host.lowercase(),
                    if (uri.port ==
                        -1
                    ) {
                        DEFAULT_HTTPS_PORT
                    } else {
                        uri.port
                    },
                )
            }
        } catch (_: URISyntaxException) {
            null
        }

        private const val DEFAULT_HTTPS_PORT = 443

        /** The URL when it is `https://` with a host, otherwise `null`. */
        public fun secureUrl(url: String): String? {
            val trimmed = url.trim()
            val uri =
                try {
                    URI(trimmed)
                } catch (_: URISyntaxException) {
                    return null
                }
            if (uri.host.isNullOrEmpty() || !uri.scheme.equals("https", ignoreCase = true)) return null
            return trimmed
        }
    }
}
