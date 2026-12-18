package dev.companion.domain.fake

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.StopReason
import dev.companion.domain.port.LlmGateway
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow

/** Replays a scripted answer and records every request it receives. */
class FakeLlmGateway(var script: List<ChatDelta> = answer("Hello from a fake Claude.")) : LlmGateway {
    val requests = mutableListOf<ChatRequest>()

    override fun stream(request: ChatRequest): Flow<ChatDelta> {
        requests += request
        return script.asFlow()
    }

    companion object {
        /** A normal answer split into word-sized chunks. */
        fun answer(text: String): List<ChatDelta> =
            text.split(" ").mapIndexed { i, word -> ChatDelta.Text(if (i == 0) word else " $word") } +
                ChatDelta.Completed(StopReason.END_TURN, usage = null)
    }
}
