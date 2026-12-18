package dev.companion.domain.model

/** Output of a speech-to-text session. */
public sealed interface SpeechResult {
    public data class Partial(val text: String) : SpeechResult

    public data class Final(val text: String) : SpeechResult

    public data class Error(val reason: String) : SpeechResult
}

/** A Duet notification from the official Claude app, shown as a pager card (F5). */
public data class DuetNotification(val key: String, val title: String, val text: String, val postedAtMs: Long)
