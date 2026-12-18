package dev.companion.domain.model

/** A ready-made question on the Look card, picked with the wheel (F2). */
public data class LookPrompt(val id: String, val label: String, val question: String) {
    init {
        require(id.isNotBlank()) { "look prompt id must not be blank" }
        require(label.isNotBlank()) { "look prompt '$id' needs a label" }
        require(question.isNotBlank()) { "look prompt '$id' needs a question" }
    }
}

/** Look feature configuration (docs/configuration.md#look). */
public data class LookSettings(
    val prompts: List<LookPrompt> = DEFAULT_PROMPTS,
    /** Mode used for Look questions; `null` uses the default mode. */
    val modeId: String? = null,
) {
    init {
        require(prompts.isNotEmpty()) { "at least one look prompt is required" }
        require(prompts.map { it.id }.toSet().size == prompts.size) { "look prompt ids must be unique" }
    }

    public companion object {
        public val DEFAULT_PROMPTS: List<LookPrompt> =
            listOf(
                LookPrompt("describe", "What is this?", "What am I looking at? Answer in two or three sentences."),
                LookPrompt("read", "Read it", "Read out all the text you can see, exactly as written."),
            )
    }
}
