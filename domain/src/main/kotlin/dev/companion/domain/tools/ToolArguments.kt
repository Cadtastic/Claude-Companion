package dev.companion.domain.tools

import dev.companion.domain.model.ToolArgument
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Turns a tool call's JSON input into name and value pairs the person can check
 * before allowing it (ADR-0016). Nothing is hidden: every leaf value is listed,
 * long values are cut in the middle so both ends stay visible, and input that
 * is not a JSON object is shown whole as one `input` entry.
 */
public object ToolArguments {
    /** Upper bound on listed pairs; past it one entry says how many were left out. */
    public const val MAX_ENTRIES: Int = 32

    /** Upper bound on one value's length. */
    public const val MAX_VALUE_CHARS: Int = 240

    private const val ROOT = "input"
    private val json = Json { isLenient = false }

    public fun flatten(inputJson: String): List<ToolArgument> {
        val root =
            try {
                json.parseToJsonElement(inputJson)
            } catch (_: SerializationException) {
                return listOf(ToolArgument(ROOT, shorten(inputJson)))
            } catch (_: IllegalArgumentException) {
                return listOf(ToolArgument(ROOT, shorten(inputJson)))
            }
        val out = mutableListOf<ToolArgument>()
        walk(if (root is JsonObject) "" else ROOT, root, out)
        if (out.size <= MAX_ENTRIES) return out
        val hidden = out.size - (MAX_ENTRIES - 1)
        return out.take(MAX_ENTRIES - 1) + ToolArgument("…", "$hidden more values")
    }

    /** A short spoken summary of the first few values, such as "entity id lock.front". */
    public fun spoken(arguments: List<ToolArgument>, maxEntries: Int = 3): String =
        arguments.take(maxEntries).joinToString(", ") { arg ->
            val name = arg.name.substringAfterLast('.').replace('_', ' ')
            "$name ${arg.value.take(SPOKEN_VALUE_CHARS)}"
        }

    private const val SPOKEN_VALUE_CHARS = 60

    private fun walk(path: String, element: JsonElement, out: MutableList<ToolArgument>) {
        when (element) {
            is JsonObject ->
                if (element.isEmpty()) {
                    if (path.isNotEmpty()) out += ToolArgument(path, "{}")
                } else {
                    element.forEach { (key, value) -> walk(if (path.isEmpty()) key else "$path.$key", value, out) }
                }
            is JsonArray ->
                if (element.isEmpty()) {
                    out += ToolArgument(path, "[]")
                } else {
                    element.forEachIndexed { index, value -> walk("$path[$index]", value, out) }
                }
            JsonNull -> out += ToolArgument(path, "null")
            is JsonPrimitive -> out += ToolArgument(path, shorten(element.content))
        }
    }

    private fun shorten(value: String): String {
        if (value.length <= MAX_VALUE_CHARS) return value
        val kept = MAX_VALUE_CHARS - 1
        val head = (kept + 1) / 2
        return value.take(head) + "…" + value.takeLast(kept - head)
    }
}
