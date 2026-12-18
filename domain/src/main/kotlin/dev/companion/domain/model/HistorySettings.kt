package dev.companion.domain.model

/**
 * How conversation history is kept on the device (docs/configuration.md#history).
 *
 * The R1 is a low-trust device (docs/security.md), so the defaults keep little:
 * a week of text, no images.
 */
public data class HistorySettings(
    /** Save history to disk. `false` keeps it in memory only and wipes what was saved. */
    val persist: Boolean = true,
    /** Messages older than this many days are deleted. */
    val retentionDays: Int = DEFAULT_RETENTION_DAYS,
    /** Older messages beyond this count are deleted from each conversation. */
    val maxMessagesPerConversation: Int = DEFAULT_MAX_MESSAGES,
    /** Save camera images with the history. Off by default: images are large and revealing. */
    val storeImages: Boolean = false,
) {
    init {
        require(retentionDays in 1..MAX_RETENTION_DAYS) { "retentionDays must be between 1 and $MAX_RETENTION_DAYS" }
        require(maxMessagesPerConversation in MIN_MESSAGES..MAX_MESSAGES) {
            "maxMessagesPerConversation must be between $MIN_MESSAGES and $MAX_MESSAGES"
        }
    }

    public companion object {
        public const val DEFAULT_RETENTION_DAYS: Int = 7
        public const val MAX_RETENTION_DAYS: Int = 365
        public const val DEFAULT_MAX_MESSAGES: Int = 100

        /** One exchange: a user turn and its answer. */
        public const val MIN_MESSAGES: Int = 2
        public const val MAX_MESSAGES: Int = 10_000
    }
}
