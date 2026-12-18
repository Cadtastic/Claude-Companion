package dev.companion.domain.fake

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.StopReason
import dev.companion.domain.model.ToolCall
import dev.companion.domain.port.LlmGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow

/**
 * Replays a scripted answer and records every request it receives. Scripts in
 * [queue] are used first, one per request (for tool loops); then [script].
 */
class FakeLlmGateway(var script: List<ChatDelta> = answer("Hello from a fake Claude.")) : LlmGateway {
    val requests = mutableListOf<ChatRequest>()
    val queue = ArrayDeque<List<ChatDelta>>()

    override fun stream(request: ChatRequest): Flow<ChatDelta> {
        requests += request
        return (queue.removeFirstOrNull() ?: script).asFlow()
    }

    companion object {
        /** A normal answer split into word-sized chunks. */
        fun answer(text: String): List<ChatDelta> =
            text.split(" ").mapIndexed { i, word -> ChatDelta.Text(if (i == 0) word else " $word") } +
                ChatDelta.Completed(StopReason.END_TURN, usage = null)

        /** Claude asks for [calls]; the turn replays each call as an opaque block. */
        fun toolUse(vararg calls: ToolCall, text: String? = null): List<ChatDelta> =
            listOfNotNull(text?.let { ChatDelta.Text(it) }) +
                ChatDelta.Completed(
                    StopReason.TOOL_USE,
                    usage = null,
                    toolCalls = calls.toList(),
                    turn = calls.map { ContentPart.Replay("""{"type":"tool_use","id":"${it.id}"}""") },
                )
    }
}
