package dev.companion.domain.model

/** Everything an [dev.companion.domain.port.LlmGateway] needs for one streamed answer. */
public data class ChatRequest(
    val model: String,
    val systemPrompt: String?,
    val messages: List<Message>,
    val maxTokens: Long,
    val effort: Effort? = null,
    val refusalFallback: Boolean = true,
    /** Tools the device runs itself (ADR-0016). Names are unique. */
    val tools: List<ToolSpec> = emptyList(),
    /** Servers the API calls through its MCP connector (ADR-0016). */
    val remoteToolServers: List<RemoteToolServer> = emptyList(),
) {
    init {
        require(model.isNotBlank()) { "model must not be blank" }
        require(messages.isNotEmpty()) { "messages must not be empty" }
        require(messages.first().role == Role.USER) { "the first message must come from the user" }
        require(maxTokens > 0) { "maxTokens must be positive" }
        require(tools.map { it.name }.toSet().size == tools.size) { "tool names must be unique" }
    }
}

/** How much effort the model spends; maps to the API's effort levels. `null` uses the model default. */
public enum class Effort { LOW, MEDIUM, HIGH, XHIGH, MAX }

/** Incremental output of a streamed answer. A stream ends with exactly one terminal item. */
public sealed interface ChatDelta {
    /** A chunk of answer text. */
    public data class Text(val text: String) : ChatDelta

    /**
     * Terminal: the answer finished normally.
     *
     * When [stopReason] is [StopReason.TOOL_USE], [toolCalls] lists the tools
     * Claude wants the device to run, and [turn] is the whole assistant turn
     * to send back, unchanged, with the results. [turn] is also set for
     * [StopReason.PAUSED], where the turn is sent back to let Claude continue.
     */
    public data class Completed(
        val stopReason: StopReason,
        val usage: TokenUsage?,
        val toolCalls: List<ToolCall> = emptyList(),
        val turn: List<ContentPart> = emptyList(),
    ) : ChatDelta

    /** Not terminal: a tool Claude asked for changed [stage]. Only answers that offer tools emit it. */
    public data class ToolActivity(val title: String, val stage: ToolStage) : ChatDelta

    /** Terminal: the model declined to answer. [category] is the API's refusal category, if any. */
    public data class Refused(val category: String?) : ChatDelta

    /** Terminal: the request failed. */
    public data class Failed(val error: LlmError) : ChatDelta
}

public enum class StopReason {
    END_TURN,
    MAX_TOKENS,
    STOP_SEQUENCE,

    /** Claude asked for one or more client tools (see [ChatDelta.Completed.toolCalls]). */
    TOOL_USE,

    /** The API paused a long server-side turn; sending the turn back lets it continue. */
    PAUSED,
    OTHER,
}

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
