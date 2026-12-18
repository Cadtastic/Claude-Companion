package dev.companion.data.tools

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.util.Base64

/**
 * Header rules of the MCP Streamable HTTP transport, revision 2026-07-28:
 * `Mcp-Name`, and `Mcp-Param-{name}` for tool parameters a server marks with
 * `x-mcp-header`. Clients must mirror those parameters, and must drop tools
 * whose annotations break the rules.
 */
internal object McpHeaders {
    private const val ANNOTATION = "x-mcp-header"
    private const val SENTINEL_PREFIX = "=?base64?"
    private const val SENTINEL_SUFFIX = "?="
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private val TOKEN = Regex("^[!#$%&'*+.^_`|~0-9A-Za-z-]+$")
    private val PRIMITIVE_TYPES = setOf("string", "integer", "boolean")

    /** A parameter to mirror: the header name part and the property path from the arguments root. */
    data class Param(val header: String, val path: List<String>)

    /**
     * The parameters [schema] marks for mirroring, or `null` when an annotation
     * breaks the rules (the tool must then be left out).
     */
    fun params(schema: JsonObject): List<Param>? {
        val found = mutableListOf<Param>()
        if (!walk(schema, path = emptyList(), pureChain = true, found)) return null
        val names = found.map { it.header.lowercase() }
        return if (names.toSet().size == names.size) found else null
    }

    /** Walks every node; an annotation is only valid on a primitive property reached through `properties` keys alone. */
    private fun walk(node: JsonElement, path: List<String>, pureChain: Boolean, found: MutableList<Param>): Boolean {
        when (node) {
            is JsonArray -> return node.all { walk(it, path, pureChain = false, found) }
            !is JsonObject -> return true
            else -> Unit
        }
        val obj = node as JsonObject
        obj[ANNOTATION]?.let { annotation ->
            val header = (annotation as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return false
            if (!pureChain || path.isEmpty() || !TOKEN.matches(header)) return false
            val type = (obj["type"] as? JsonPrimitive)?.contentOrNull
            if (type !in PRIMITIVE_TYPES) return false
            found += Param(header, path)
        }
        for ((key, child) in obj) {
            if (key == ANNOTATION) continue
            if (key == "properties" && child is JsonObject) {
                for ((name, property) in child) {
                    if (!walk(property, path + name, pureChain, found)) return false
                }
            } else if (!walk(child, path, pureChain = false, found)) {
                return false
            }
        }
        return true
    }

    /** `Mcp-Param-*` headers for [arguments]; parameters with no value (or null) are omitted. */
    fun values(params: List<Param>, arguments: JsonObject): Map<String, String> = params
        .mapNotNull { param ->
            val value = valueAt(arguments, param.path) ?: return@mapNotNull null
            "Mcp-Param-${param.header}" to value
        }.toMap()

    private fun valueAt(arguments: JsonObject, path: List<String>): String? {
        var node: JsonElement = arguments
        for (key in path) node = (node as? JsonObject)?.get(key) ?: return null
        val primitive = node as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        return when {
            primitive.isString -> encode(primitive.content)
            primitive.booleanOrNull != null -> primitive.booleanOrNull.toString()
            primitive.longOrNull != null -> primitive.longOrNull!!.takeIf {
                it in -MAX_SAFE_INTEGER..MAX_SAFE_INTEGER
            }?.toString()
            else -> null
        }
    }

    /** A header value as is when it is plain visible ASCII, otherwise in the Base64 sentinel form. */
    fun encode(value: String): String {
        if (value.isEmpty()) return value
        val plain =
            value.all { it == '\t' || it.code in 0x20..0x7E } &&
                value.first() != ' ' &&
                value.last() != ' ' &&
                value.first() != '\t' &&
                value.last() != '\t' &&
                !(value.startsWith(SENTINEL_PREFIX) && value.endsWith(SENTINEL_SUFFIX))
        if (plain) return value
        return SENTINEL_PREFIX + Base64.getEncoder().encodeToString(value.toByteArray(Charsets.UTF_8)) + SENTINEL_SUFFIX
    }
}
