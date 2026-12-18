package dev.companion.data.capture

import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.StopReason
import dev.companion.domain.port.CaptureOrganizer
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.OrganizeResult
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/**
 * Organises a voice capture with Claude (F9, ADR-0013). The capture prompt
 * replaces the mode's system prompt; the mode supplies model, effort and the
 * refusal fallback setting. Captures never enter conversation history.
 *
 * Claude is asked for a small JSON document. Parsing is forgiving (code
 * fences, unknown kinds, extra fields), and anything unusable is reported as
 * [OrganizeFailure.Unreadable] so the caller can keep the raw transcript.
 */
public class ClaudeCaptureOrganizer(private val llm: LlmGateway) : CaptureOrganizer {
    override suspend fun organize(
        transcript: String,
        mode: Mode,
        instructions: String,
        maxTokens: Long,
    ): OrganizeResult {
        require(transcript.isNotBlank()) { "transcript must not be blank" }
        val request =
            ChatRequest(
                model = mode.model,
                systemPrompt = systemPrompt(instructions),
                messages = listOf(Message.user("<transcript>\n${transcript.trim()}\n</transcript>")),
                maxTokens = minOf(maxTokens, mode.maxTokens),
                effort = mode.effort,
                refusalFallback = mode.refusalFallback,
            )

        val answer = StringBuilder()
        var result: OrganizeResult? = null
        llm.stream(request).collect { delta ->
            when (delta) {
                is ChatDelta.Text -> answer.append(delta.text)
                // A cut-off answer is almost always broken JSON; don't pretend otherwise.
                is ChatDelta.Completed ->
                    result =
                        if (delta.stopReason == StopReason.MAX_TOKENS) {
                            OrganizeResult.Failed(OrganizeFailure.Unreadable)
                        } else {
                            parse(answer.toString())
                        }
                is ChatDelta.Refused -> result = OrganizeResult.Failed(OrganizeFailure.Refused(delta.category))
                is ChatDelta.ToolActivity -> Unit
                is ChatDelta.Failed -> result = OrganizeResult.Failed(OrganizeFailure.Llm(delta.error))
            }
        }
        return result ?: OrganizeResult.Failed(OrganizeFailure.Unreadable)
    }

    public companion object {
        internal const val MAX_ITEMS: Int = 50
        internal const val MAX_TITLE: Int = 200
        internal const val MAX_DETAILS: Int = 4_000
        internal const val MAX_TAGS: Int = 10

        private val json = Json { ignoreUnknownKeys = true }

        internal val BASE_PROMPT: String =
            """
            You turn a spoken ramble into a short list of tasks and notes.
            The transcript comes from on-device speech recognition: it has no punctuation and may contain
            misheard words. Fix a misheard word only when the intended one is obvious.

            Rules:
            - A task is something the speaker needs to do. A note is something to remember or an idea.
            - One item per distinct task or idea. Do not add anything the speaker did not say.
            - title: under 80 characters. Start tasks with a verb.
            - details: extra context the speaker gave, or an empty string.
            - due: when the speaker said it is due, in their own words (for example "Friday"), or null.
              Never invent or convert dates.
            - tags: a few lowercase words that group the item, or an empty list.
            - If the ramble holds no clear task, return one note with its gist.

            Reply with JSON only, no prose and no code fence, in exactly this shape:
            {"items":[{"kind":"task","title":"...","details":"...","due":null,"tags":["..."]}]}
            """.trimIndent()

        internal fun systemPrompt(instructions: String): String = if (instructions.isBlank()) {
            BASE_PROMPT
        } else {
            "$BASE_PROMPT\n\nAlso follow these instructions from the user:\n${instructions.trim()}"
        }

        /** Reads Claude's answer; tolerant of code fences and stray text around the JSON object. */
        internal fun parse(answer: String): OrganizeResult {
            val start = answer.indexOf('{')
            val end = answer.lastIndexOf('}')
            if (start < 0 || end <= start) return OrganizeResult.Failed(OrganizeFailure.Unreadable)
            val items =
                try {
                    json
                        .parseToJsonElement(answer.substring(start, end + 1))
                        .jsonObject["items"]
                        ?.jsonArray
                        .orEmpty()
                        .mapNotNull { (it as? JsonObject)?.toItem() }
                        .take(MAX_ITEMS)
                } catch (_: SerializationException) {
                    return OrganizeResult.Failed(OrganizeFailure.Unreadable)
                } catch (_: IllegalArgumentException) {
                    return OrganizeResult.Failed(OrganizeFailure.Unreadable)
                }
            return if (items.isEmpty()) {
                OrganizeResult.Failed(OrganizeFailure.Unreadable)
            } else {
                OrganizeResult.Organized(items)
            }
        }

        private fun JsonObject.toItem(): CaptureItem? {
            val title = string("title")?.take(MAX_TITLE) ?: return null
            val kind = if (string("kind").equals("task", ignoreCase = true)) CaptureKind.TASK else CaptureKind.NOTE
            val tags =
                (this["tags"] as? JsonArray)
                    .orEmpty()
                    .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(MAX_TAGS)
            return CaptureItem(
                kind = kind,
                title = title,
                details = string("details")?.take(MAX_DETAILS).orEmpty(),
                due = string("due"),
                tags = tags,
            )
        }

        /** A trimmed, non-blank string field, or null. */
        private fun JsonObject.string(name: String): String? {
            val value = this[name]
            if (value == null || value is JsonNull || value !is JsonPrimitive || !value.isString) return null
            return value.content.trim().takeIf { it.isNotEmpty() }
        }
    }
}
