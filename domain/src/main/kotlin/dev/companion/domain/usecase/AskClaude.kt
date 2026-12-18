package dev.companion.domain.usecase

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.model.Role
import dev.companion.domain.model.StopReason
import dev.companion.domain.model.ToolApproval
import dev.companion.domain.model.ToolCall
import dev.companion.domain.model.ToolResult
import dev.companion.domain.model.ToolSettings
import dev.companion.domain.model.ToolStage
import dev.companion.domain.port.ConversationRepository
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.ToolApprover
import dev.companion.domain.tools.ToolArguments
import dev.companion.domain.tools.ToolCatalog
import dev.companion.domain.tools.ToolEntry
import dev.companion.domain.tools.ToolSet
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends a user message to Claude using the active [Mode] and recent history,
 * streams the answer, and saves the exchange once it completes.
 *
 * The user turn and the answer are saved together only after a successful
 * answer, so a failed or refused request never leaves a dangling user turn in
 * the history.
 *
 * With a [ToolCatalog] and tools turned on (F10, ADR-0016), Claude may ask for
 * the person's own tools. This use case runs that loop: each tool that needs
 * approval goes to the [ToolApprover] first, results go back to Claude, and
 * the loop stops after [ToolSettings.maxRoundsPerAnswer] rounds. Only the
 * spoken question and the final text are saved; tool calls and results stay
 * out of history.
 */
public class AskClaude(
    private val llm: LlmGateway,
    private val conversations: ConversationRepository,
    private val settings: SettingsRepository,
    private val historyLimit: Int = DEFAULT_HISTORY_LIMIT,
    private val tools: ToolCatalog? = null,
) {
    init {
        require(historyLimit >= 0) { "historyLimit must not be negative" }
    }

    public operator fun invoke(
        conversationId: String,
        message: Message,
        modeId: String? = null,
        approver: ToolApprover = ToolApprover.DENY_ALL,
    ): Flow<ChatDelta> = flow {
        require(message.role == Role.USER) { "AskClaude sends user messages only" }
        val current = settings.settings.first()
        val mode = modeId?.let(current::mode) ?: current.defaultMode
        val history =
            conversations
                .get(conversationId)
                ?.recent(historyLimit)
                .orEmpty()
                .map { it.withoutImages() }
        val toolSet = tools?.snapshot(current.tools) ?: ToolSet.EMPTY
        val exchange = Exchange(mode, current.tools, toolSet, approver, trimToUserFirst(history + message))

        val answer = exchange.run(this) ?: return@flow
        if (answer.isNotEmpty()) {
            // Both turns or neither: a cancellation between the two writes must not orphan the user turn.
            withContext(NonCancellable) {
                conversations.append(conversationId, message)
                conversations.append(conversationId, Message.assistant(answer))
            }
        }
        emit(exchange.completed)
    }

    /** One answer, which may span several requests while Claude uses tools. */
    private inner class Exchange(
        private val mode: Mode,
        private val toolSettings: ToolSettings,
        private val toolSet: ToolSet,
        private val approver: ToolApprover,
        initial: List<Message>,
    ) {
        private val messages = initial.toMutableList()
        private val answer = StringBuilder()
        private var toolRounds = 0
        lateinit var completed: ChatDelta.Completed

        /**
         * Streams the answer to [out] and returns its full text, or `null` after
         * emitting a terminal refusal or failure. The final [ChatDelta.Completed]
         * is left in [completed] for the caller to emit after saving.
         */
        suspend fun run(out: FlowCollector<ChatDelta>): String? {
            // Each pass is one request; tool rounds are bounded, plus one more pass for the closing answer.
            repeat(toolSettings.maxRoundsPerAnswer + 2) {
                val end = request(out) ?: return null
                val calls = end.toolCalls
                when {
                    end.stopReason == StopReason.TOOL_USE && calls.isNotEmpty() -> {
                        messages += Message(Role.ASSISTANT, end.turn)
                        messages += Message(Role.USER, runTools(calls, out))
                        toolRounds++
                    }
                    end.stopReason == StopReason.PAUSED && end.turn.isNotEmpty() -> {
                        messages += Message(Role.ASSISTANT, end.turn)
                    }
                    else -> {
                        completed = end.copy(toolCalls = emptyList(), turn = emptyList())
                        return answer.toString()
                    }
                }
            }
            // Claude kept asking for tools after being told it was out of rounds.
            completed = ChatDelta.Completed(StopReason.OTHER, usage = null)
            return answer.toString()
        }

        /** One request. Returns the terminal [ChatDelta.Completed], or null after forwarding a refusal or failure. */
        private suspend fun request(out: FlowCollector<ChatDelta>): ChatDelta.Completed? {
            var end: ChatDelta.Completed? = null
            var separated = answer.isEmpty()
            llm.stream(toRequest()).collect { delta ->
                when (delta) {
                    is ChatDelta.Text -> {
                        // Text from a later round starts a new sentence rather than running on.
                        if (!separated && answer.isNotEmpty() && !answer.last().isWhitespace()) {
                            answer.append(' ')
                            out.emit(ChatDelta.Text(" "))
                        }
                        separated = true
                        answer.append(delta.text)
                        out.emit(delta)
                    }
                    is ChatDelta.Completed -> end = delta
                    is ChatDelta.ToolActivity -> out.emit(delta)
                    is ChatDelta.Refused, is ChatDelta.Failed -> out.emit(delta)
                }
            }
            return end
        }

        private suspend fun runTools(calls: List<ToolCall>, out: FlowCollector<ChatDelta>): List<ContentPart> =
            calls.map { call -> ContentPart.ToolOutput(call.id, runTool(call, out)) }

        private suspend fun runTool(call: ToolCall, out: FlowCollector<ChatDelta>): ToolResult {
            if (toolRounds >= toolSettings.maxRoundsPerAnswer) return ToolResult(OUT_OF_ROUNDS, isError = true)
            val catalog = tools ?: return ToolResult(UNKNOWN_TOOL, isError = true)
            val entry = toolSet.resolve(call.name) ?: return ToolResult(UNKNOWN_TOOL, isError = true)
            val title = entry.tool.displayName
            if (entry.needsApproval) {
                out.emit(ChatDelta.ToolActivity(title, ToolStage.WAITING_FOR_APPROVAL))
                if (!approve(entry, call)) {
                    out.emit(ChatDelta.ToolActivity(title, ToolStage.DECLINED))
                    return ToolResult(DECLINED, isError = true)
                }
            }
            out.emit(ChatDelta.ToolActivity(title, ToolStage.RUNNING))
            val result = catalog.call(entry, call.inputJson)
            out.emit(ChatDelta.ToolActivity(title, if (result.isError) ToolStage.FAILED else ToolStage.DONE))
            return result.copy(text = cut(result.text.ifEmpty { EMPTY_RESULT }))
        }

        private suspend fun approve(entry: ToolEntry, call: ToolCall): Boolean {
            val approval =
                ToolApproval(
                    serverId = entry.server.id,
                    toolName = entry.tool.name,
                    title = entry.tool.displayName,
                    arguments = call.inputJson.take(ToolApproval.MAX_RAW_CHARS),
                    details = ToolArguments.flatten(call.inputJson),
                    timeoutMillis = toolSettings.confirmTimeoutSeconds * MILLIS_PER_SECOND,
                )
            // The approver owns the answer timeout, because it starts only once the question
            // has been shown and spoken. This outer guard only stops a stuck approver.
            val guard = approval.timeoutMillis + APPROVER_GUARD_MILLIS
            return withTimeoutOrNull(guard) { approver.approve(approval) } ?: false
        }

        private fun cut(text: String): String {
            val max = toolSettings.maxResultChars
            return if (text.length <= max) text else text.take(max) + TRUNCATED
        }

        private fun toRequest(): ChatRequest {
            val offersTools = !toolSet.isEmpty
            val instructions = toolSettings.instructions.takeIf { offersTools && it.isNotBlank() }
            val system = listOfNotNull(mode.systemPrompt.ifBlank { null }, instructions).joinToString("\n\n")
            return ChatRequest(
                model = mode.model,
                systemPrompt = system.ifBlank { null },
                messages = messages.toList(),
                maxTokens = mode.maxTokens,
                effort = mode.effort,
                refusalFallback = mode.refusalFallback,
                tools = toolSet.specs,
                remoteToolServers = toolSet.remote,
            )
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

    public companion object {
        /** Messages of history sent with each request; small to suit short voice exchanges. */
        public const val DEFAULT_HISTORY_LIMIT: Int = 20

        internal const val IMAGE_PLACEHOLDER: String = "[image shared earlier]"
        internal const val DECLINED: String = "The user declined this action on the device. Do not retry it."
        internal const val OUT_OF_ROUNDS: String =
            "Tool limit reached for this answer. Answer now with what you have, without more tools."
        internal const val UNKNOWN_TOOL: String = "No such tool is available."
        internal const val EMPTY_RESULT: String = "(the tool returned nothing)"
        internal const val TRUNCATED: String = "\n[result cut to fit]"
        private const val APPROVER_GUARD_MILLIS = 60_000L
        private const val MILLIS_PER_SECOND = 1_000L
    }
}
