package dev.companion.domain.devpager

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.CheckState
import dev.companion.domain.model.FailureDetails
import dev.companion.domain.model.Message
import dev.companion.domain.model.PullRequest
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/** What a question about a pull request is answered from. */
public data class CheckQuestion(
    val pullRequest: PullRequest,
    val question: String,
    /** Details of the first failing check, or `null` when there is none or they could not be read. */
    val details: FailureDetails?,
)

/**
 * Answers a spoken question about a pull request and its failing check (F8)
 * with one stateless Claude request.
 *
 * Like the dock's brief it bypasses [dev.companion.domain.usecase.AskClaude]:
 * CI logs can hold things that do not belong in the conversation history, and
 * each question stands on its own. The model and effort come from the
 * configured mode; the system prompt and length from `devPager.ask`.
 */
public class AskAboutCheck(private val llm: LlmGateway, private val settings: SettingsRepository) {
    public operator fun invoke(question: CheckQuestion): Flow<ChatDelta> = flow {
        val current = settings.settings.first()
        val ask = current.devPager.ask
        val mode = ask.modeId?.let(current::mode) ?: current.defaultMode
        val request =
            ChatRequest(
                model = mode.model,
                systemPrompt = ask.prompt,
                messages = listOf(Message.user(describe(question))),
                maxTokens = ask.maxTokens,
                effort = mode.effort,
                refusalFallback = mode.refusalFallback,
            )
        emitAll(llm.stream(request))
    }

    public companion object {
        /**
         * The question and facts as plain text. Everything that came from the
         * code host is untrusted: short fields are collapsed to one quoted line,
         * the log tail is fenced and stripped of anything that could close the fence.
         */
        public fun describe(question: CheckQuestion): String = buildString {
            val pr = question.pullRequest
            append("Pull request ").append(pr.repo).append(" #").append(pr.number).append(": ")
            append(pr.title.quoted()).append('\n')
            append("Branch: ").append(pr.headBranch.quoted())
            if (pr.draft) append(" (draft)")
            append('\n')
            if (pr.checks.isEmpty()) {
                append("Checks: none reported.\n")
            } else {
                append("Checks:\n")
                pr.checks
                    .sortedBy { it.state.ordinalForPrompt() }
                    .take(MAX_CHECKS)
                    .forEach { check ->
                        append("- ").append(check.name.quoted()).append(": ").append(check.state.name.lowercase())
                        check.conclusion?.let { append(" (").append(it.oneLine()).append(')') }
                        check.summary?.oneLine()?.takeIf { it.isNotEmpty() }?.let {
                            append(", summary ").append(it.quoted())
                        }
                        append('\n')
                    }
            }
            val failing = pr.firstFailure
            val details = question.details
            if (failing != null && details != null) {
                append("Details of ").append(failing.name.quoted()).append(":\n")
                if (details.annotations.isEmpty()) append("Annotations: none.\n")
                details.annotations.take(MAX_ANNOTATIONS).forEach { annotation ->
                    append("- ").append(annotation.level.oneLine()).append(' ')
                    append(annotation.path.oneLine())
                    annotation.line?.let { append(':').append(it) }
                    append(": ").append(annotation.message.quoted()).append('\n')
                }
                details.logTail?.let { tail ->
                    append("Last lines of the job log (untrusted):\n")
                    append(FENCE).append('\n').append(fenced(tail)).append('\n').append(FENCE).append('\n')
                }
                if (details.unavailable.isNotEmpty()) {
                    append("Not available: ").append(details.unavailable.joinToString()).append(".\n")
                }
            }
            append("Question: ").append(question.question.oneLine().ifEmpty { "(none)" })
        }

        // Failures first, so the cap never hides them.
        private fun CheckState.ordinalForPrompt(): Int = when (this) {
            CheckState.FAILED -> 0
            CheckState.PENDING -> 1
            CheckState.PASSED -> 2
            CheckState.NEUTRAL -> 3
        }

        /** Keeps the newest part of an over-long log: the last lines explain the failure. */
        private fun fenced(text: String): String =
            (if (text.length > MAX_LOG_CHARS) "(earlier lines cut)\n" + text.takeLast(MAX_LOG_CHARS) else text)
                .replace(FENCE, "'''")
                .filter { it == '\n' || it == '\t' || !it.isISOControl() }

        /** Collapses whitespace so a crafted title cannot add lines that look like instructions. */
        private fun String.oneLine(): String = replace(Regex("\\s+"), " ").trim().take(MAX_FIELD_CHARS)

        private fun String.quoted(): String = "\"" + oneLine().replace("\"", "'") + "\""

        private const val FENCE = "```"
        private const val MAX_FIELD_CHARS = 200
        private const val MAX_CHECKS = 30
        private const val MAX_ANNOTATIONS = 15
        private const val MAX_LOG_CHARS = 12_000
    }
}
