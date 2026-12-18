package dev.companion.domain.model

/**
 * A conversation mode on the mode dial (F3). Model IDs are plain strings so new
 * Claude models need no code change (docs/configuration.md#modes-and-models).
 */
public data class Mode(
    val id: String,
    val name: String,
    val model: String,
    val systemPrompt: String,
    val speak: Boolean = true,
    val effort: Effort? = null,
    val maxTokens: Long = DEFAULT_MAX_TOKENS,
    val refusalFallback: Boolean = true,
) {
    init {
        require(id.isNotBlank()) { "mode id must not be blank" }
        require(model.isNotBlank()) { "mode '$id' needs a model" }
        require(maxTokens > 0) { "mode '$id' needs a positive maxTokens" }
    }

    public companion object {
        public const val DEFAULT_MAX_TOKENS: Long = 64_000
    }
}
