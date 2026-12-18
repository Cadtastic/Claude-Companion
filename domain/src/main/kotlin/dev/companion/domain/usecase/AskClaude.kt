package dev.companion.domain.usecase

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.model.Role
import dev.companion.domain.port.ConversationRepository
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/**
 * Sends a user message to Claude using the active [Mode] and recent history,
 * streams the answer, and saves the exchange once it completes.
 *
 * The user turn and the answer are saved together only after a successful
 * answer, so a failed or refused request never leaves a dangling user turn in
 * the history.
 */
public class AskClaude(
    private val llm: LlmGateway,
    private val conversations: ConversationRepository,
    private val settings: SettingsRepository,
    private val historyLimit: Int = DEFAULT_HISTORY_LIMIT,
) {
    init {
        require(historyLimit >= 0) { "historyLimit must not be negative" }
    }

    public operator fun invoke(conversationId: String, message: Message, modeId: String? = null): Flow<ChatDelta> =
        flow {
            require(message.role == Role.USER) { "AskClaude sends user messages only" }
            val current = settings.settings.first()
            val mode = modeId?.let(current::mode) ?: current.defaultMode
            val history =
                conversations
                    .get(conversationId)
                    ?.recent(historyLimit)
                    .orEmpty()
                    .map { it.withoutImages() }
            val request = mode.toRequest(trimToUserFirst(history + message))

            val answer = StringBuilder()
            llm.stream(request).collect { delta ->
                if (delta is ChatDelta.Text) answer.append(delta.text)
                if (delta is ChatDelta.Completed && answer.isNotEmpty()) {
                    // Both turns or neither: a cancellation between the two writes must not orphan the user turn.
                    withContext(NonCancellable) {
                        conversations.append(conversationId, message)
                        conversations.append(conversationId, Message.assistant(answer.toString()))
                    }
                }
                emit(delta)
            }
        }

    /**
     * Earlier images are not re-sent: they cost tokens and latency on every turn.
     * The conversation keeps them; only the outgoing history is slimmed.
     */
    private fun Message.withoutImages(): Message {
        if (content.none { it is ContentPart.Image }) return this
        val parts = content.map { if (it is ContentPart.Image) ContentPart.Text(IMAGE_PLACEHOLDER) else it }
        return copy(content = parts)
    }

    private fun trimToUserFirst(messages: List<Message>): List<Message> = messages.dropWhile { it.role != Role.USER }

    private fun Mode.toRequest(messages: List<Message>): ChatRequest = ChatRequest(
        model = model,
        systemPrompt = systemPrompt.ifBlank { null },
        messages = messages,
        maxTokens = maxTokens,
        effort = effort,
        refusalFallback = refusalFallback,
    )

    public companion object {
        /** Messages of history sent with each request; small to suit short voice exchanges. */
        public const val DEFAULT_HISTORY_LIMIT: Int = 20

        internal const val IMAGE_PLACEHOLDER: String = "[image shared earlier]"
    }
}
