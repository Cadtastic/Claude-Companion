package dev.companion.domain.model

/** Output of a speech-to-text session. */
public sealed interface SpeechResult {
    public data class Partial(val text: String) : SpeechResult

    public data class Final(val text: String) : SpeechResult

    public data class Error(val reason: String) : SpeechResult
}
