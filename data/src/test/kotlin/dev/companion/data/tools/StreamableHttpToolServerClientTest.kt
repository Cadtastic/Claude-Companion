package dev.companion.data.tools

import dev.companion.domain.model.McpTool
import dev.companion.domain.model.ToolError
import dev.companion.domain.model.ToolListing
import dev.companion.domain.model.ToolResult
import dev.companion.domain.model.ToolServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StreamableHttpToolServerClientTest {
    private lateinit var server: MockWebServer
    private lateinit var client: StreamableHttpToolServerClient
    private lateinit var tools: ToolServer
    private lateinit var clientTls: HandshakeCertificates

    @BeforeEach
    fun setUp() {
        // A local HTTPS server with a throwaway certificate, since the client refuses plain HTTP.
        val localhost = InetAddress.getByName("localhost").canonicalHostName
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName(localhost).build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false) }
        server.start()
        client =
            StreamableHttpToolServerClient(
                OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build(),
            )
        tools = ToolServer("home", server.url("/api/mcp").toString(), token = "tok")
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `lists tools from a modern server with per-request metadata`() = runTest {
        server.enqueue(
            json(
                """{"jsonrpc":"2.0","id":1,"result":{"tools":[
                  {"name":"light_on","description":"Turn on","inputSchema":{"type":"object"},
                   "annotations":{"title":"Light on","readOnlyHint":false,"destructiveHint":false}},
                  {"name":"get_state","inputSchema":{"type":"object"},"annotations":{"readOnlyHint":true}},
                  {"name":"broken","inputSchema":{"type":"object","properties":{"v":{"type":"number","x-mcp-header":"V"}}}}
                ]}}""",
            ),
        )

        val listing = client.listTools(tools) as ToolListing.Listed

        assertEquals(listOf("light_on", "get_state"), listing.tools.map { it.name })
        assertEquals("Light on", listing.tools[0].title)
        assertFalse(listing.tools[0].destructiveHint)
        assertTrue(listing.tools[1].readOnlyHint)
        assertTrue(listing.tools[1].destructiveHint)
        val recorded = server.takeRequest()
        assertEquals("2026-07-28", recorded.getHeader("MCP-Protocol-Version"))
        assertEquals("tools/list", recorded.getHeader("Mcp-Method"))
        assertEquals("Bearer tok", recorded.getHeader("Authorization"))
        assertTrue(recorded.getHeader("Accept")!!.contains("text/event-stream"))
        val meta = recorded.bodyJson()["params"]!!.jsonObject["_meta"]!!.jsonObject
        assertEquals("2026-07-28", meta["io.modelcontextprotocol/protocolVersion"]!!.jsonPrimitive.content)
    }

    @Test
    fun `falls back to the initialize handshake for older servers and remembers it`() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(
                400,
            ).setBody("""{"jsonrpc":"2.0","id":null,"error":{"code":-32000,"message":"No session"}}"""),
        )
        server.enqueue(
            json("""{"jsonrpc":"2.0","id":2,"result":{"protocolVersion":"2025-06-18","capabilities":{"tools":{}}}}""")
                .setHeader("Mcp-Session-Id", "session-1"),
        )
        server.enqueue(MockResponse().setResponseCode(202))
        server.enqueue(
            sse("""{"jsonrpc":"2.0","id":3,"result":{"tools":[{"name":"echo","inputSchema":{"type":"object"}}]}}"""),
        )
        server.enqueue(sse("""{"jsonrpc":"2.0","id":4,"result":{"tools":[]}}"""))

        assertEquals(listOf("echo"), (client.listTools(tools) as ToolListing.Listed).tools.map { it.name })
        client.listTools(tools)

        server.takeRequest()
        val initialize = server.takeRequest().bodyJson()
        assertEquals("initialize", initialize["method"]!!.jsonPrimitive.content)
        assertEquals("2025-11-25", initialize["params"]!!.jsonObject["protocolVersion"]!!.jsonPrimitive.content)
        val initialized = server.takeRequest()
        assertEquals("notifications/initialized", initialized.bodyJson()["method"]!!.jsonPrimitive.content)
        assertEquals("session-1", initialized.getHeader("Mcp-Session-Id"))
        val list = server.takeRequest()
        assertEquals("session-1", list.getHeader("Mcp-Session-Id"))
        assertEquals("2025-06-18", list.getHeader("MCP-Protocol-Version"))
        assertFalse(list.bodyJson()["params"]!!.jsonObject.containsKey("_meta"))
        // The second listing goes straight to the remembered session.
        assertEquals("session-1", server.takeRequest().getHeader("Mcp-Session-Id"))
        assertEquals(5, server.requestCount)
    }

    @Test
    fun `calls a tool with name and parameter headers and reads text content`() = runTest {
        val tool =
            McpTool(
                name = "set_light",
                inputSchemaJson = """{"type":"object","properties":{"room":{"type":"string","x-mcp-header":"Room"},""" +
                    """"level":{"type":"integer"}}}""",
            )
        server.enqueue(
            json(
                """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"Kitchen on"},""" +
                    """{"type":"image","data":"AA==","mimeType":"image/png"}],"isError":false}}""",
            ),
        )

        val result = client.callTool(tools, tool, """{"room":"Küche","level":3}""")

        assertEquals(ToolResult("Kitchen on\n[image]"), result)
        val recorded = server.takeRequest()
        assertEquals("tools/call", recorded.getHeader("Mcp-Method"))
        assertEquals("set_light", recorded.getHeader("Mcp-Name"))
        assertEquals("=?base64?S8O8Y2hl?=", recorded.getHeader("Mcp-Param-Room"))
        val params = recorded.bodyJson()["params"]!!.jsonObject
        assertEquals("set_light", params["name"]!!.jsonPrimitive.content)
        assertEquals("3", params["arguments"]!!.jsonObject["level"]!!.jsonPrimitive.content)
    }

    @Test
    fun `reads the response after notifications on an SSE stream`() = runTest {
        server.enqueue(
            sse(
                """{"jsonrpc":"2.0","method":"notifications/progress","params":{"progress":1}}""",
                """{"jsonrpc":"2.0","id":1,"result":{"content":[{"type":"text","text":"done"}],"isError":true}}""",
            ),
        )

        assertEquals(ToolResult("done", isError = true), client.callTool(tools, McpTool("x"), "{}"))
    }

    @Test
    fun `follows the cursor across pages`() = runTest {
        server.enqueue(json("""{"jsonrpc":"2.0","id":1,"result":{"tools":[{"name":"a"}],"nextCursor":"p2"}}"""))
        server.enqueue(json("""{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"b"}]}}"""))

        assertEquals(listOf("a", "b"), (client.listTools(tools) as ToolListing.Listed).tools.map { it.name })
        server.takeRequest()
        assertEquals("p2", server.takeRequest().bodyJson()["params"]!!.jsonObject["cursor"]!!.jsonPrimitive.content)
    }

    @Test
    fun `refused tokens, redirects and plain http are typed failures`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        assertEquals(ToolListing.Failed(ToolError.UNAUTHORIZED), client.listTools(tools))

        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", "https://elsewhere.example/"))
        assertEquals(ToolListing.Failed(ToolError.REDIRECTED), client.listTools(tools))

        assertEquals(2, server.requestCount)
        // ToolServer already refuses these; the client checks again before sending a token.
        assertEquals(null, StreamableHttpToolServerClient.secureUrl("http://home.example/mcp"))
        assertEquals(null, StreamableHttpToolServerClient.secureUrl("https:///no-host"))
    }

    @Test
    fun `bad tool input is reported without contacting the server`() = runTest {
        val result = client.callTool(tools, McpTool("x"), "[1,2]")

        assertTrue(result.isError)
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `an event stream without line ends stops at the size cap`() = runTest {
        val small =
            StreamableHttpToolServerClient(
                OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build(),
                maxBodyBytes = 1_024,
            )
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
                "data: " + "x".repeat(10_000),
            ),
        )

        val listing = small.listTools(tools)

        assertEquals(ToolListing.Failed(ToolError.PROTOCOL, "response too large"), listing)
    }

    @Test
    fun `a cancelled call gives up the socket at once`() = runTest {
        server.enqueue(json("""{"jsonrpc":"2.0","id":1,"result":{"tools":[]}}""").setHeadersDelay(3, TimeUnit.SECONDS))

        val started = System.nanoTime()
        val outcome = withContext(Dispatchers.Default) { withTimeoutOrNull(300) { client.listTools(tools) } }

        assertNull(outcome)
        assertTrue(System.nanoTime() - started < TimeUnit.SECONDS.toNanos(2))
    }

    @Test
    fun `saved tokens only follow the same scheme, host and port`() {
        assertTrue(
            StreamableHttpToolServerClient.sameOrigin("https://Home.example/api/mcp", "https://home.example:443/other"),
        )
        assertFalse(StreamableHttpToolServerClient.sameOrigin("https://home.example/mcp", "https://evil.example/mcp"))
        assertFalse(
            StreamableHttpToolServerClient.sameOrigin("https://home.example/mcp", "https://home.example:8443/mcp"),
        )
        assertFalse(StreamableHttpToolServerClient.sameOrigin("https://home.example/mcp", "http://home.example/mcp"))
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun sse(vararg messages: String) = MockResponse()
        .setHeader("Content-Type", "text/event-stream")
        .setBody(messages.joinToString("") { ": keep-alive\nevent: message\ndata: $it\n\n" })

    private fun RecordedRequest.bodyJson(): JsonObject = Json.parseToJsonElement(body.readUtf8()).jsonObject
}
