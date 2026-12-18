package dev.companion.domain.port

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import kotlinx.coroutines.flow.Flow

/**
 * Streams an answer from a language model. Implementations never throw for API
 * failures; they emit a terminal [ChatDelta.Failed] instead.
 */
public fun interface LlmGateway {
    public fun stream(request: ChatRequest): Flow<ChatDelta>
}
