package dev.companion.domain.model

/** Everything an [dev.companion.domain.port.LlmGateway] needs for one streamed answer. */
public data class ChatRequest(
    val model: String,
    val systemPrompt: String?,
    val messages: List<Message>,
    val maxTokens: Long,
    val effort: Effort? = null,
    val refusalFallback: Boolean = true,
) {
    init {
        require(model.isNotBlank()) { "model must not be blank" }
        require(messages.isNotEmpty()) { "messages must not be empty" }
        require(messages.first().role == Role.USER) { "the first message must come from the user" }
        require(maxTokens > 0) { "maxTokens must be positive" }
    }
}

/** How much effort the model spends; maps to the API's effort levels. `null` uses the model default. */
public enum class Effort { LOW, MEDIUM, HIGH, XHIGH, MAX }

/** Incremental output of a streamed answer. A stream ends with exactly one terminal item. */
public sealed interface ChatDelta {
    /** A chunk of answer text. */
    public data class Text(val text: String) : ChatDelta

    /** Terminal: the answer finished normally. */
    public data class Completed(val stopReason: StopReason, val usage: TokenUsage?) : ChatDelta

    /** Terminal: the model declined to answer. [category] is the API's refusal category, if any. */
    public data class Refused(val category: String?) : ChatDelta

    /** Terminal: the request failed. */
    public data class Failed(val error: LlmError) : ChatDelta
}

public enum class StopReason { END_TURN, MAX_TOKENS, STOP_SEQUENCE, OTHER }

public data class TokenUsage(val inputTokens: Long, val outputTokens: Long)

/** Typed failures, so the UI can show a short, glanceable message (ARD §7). */
public sealed interface LlmError {
    public data object MissingApiKey : LlmError

    public data object Unauthorized : LlmError

    public data object RateLimited : LlmError

    public data object Overloaded : LlmError

    public data object Network : LlmError

    public data class InvalidRequest(val detail: String) : LlmError

    public data class Unknown(val detail: String) : LlmError
}
