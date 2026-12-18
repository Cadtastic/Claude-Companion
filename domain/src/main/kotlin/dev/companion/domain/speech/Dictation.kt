package dev.companion.domain.speech

import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.port.SpeechToText
import kotlinx.coroutines.withTimeoutOrNull

/** What a dictation produced. */
public sealed interface DictationResult {
    /** Everything heard, joined; may be blank when nothing was recognised. */
    public data class Heard(val transcript: String) : DictationResult

    public data class Failed(val error: SpeechError) : DictationResult
}

/**
 * Records one hold-to-talk utterance: captures until [record]'s `awaitRelease`
 * returns or `maxListenMs` passes, and joins the final segments into one
 * transcript. [onProgress] receives the transcript so far, partial guess
 * included, for a live display.
 */
public class Dictation(private val speechToText: SpeechToText) {
    public suspend fun record(
        maxListenMs: Long,
        awaitRelease: suspend () -> Unit,
        onProgress: (String) -> Unit = {},
    ): DictationResult {
        require(maxListenMs > 0) { "maxListenMs must be positive" }
        val finals = mutableListOf<String>()
        var error: SpeechError? = null
        speechToText
            .listen { withTimeoutOrNull(maxListenMs) { awaitRelease() } }
            .collect { result ->
                when (result) {
                    is SpeechResult.Partial -> onProgress(join(finals, result.text))
                    is SpeechResult.Final -> {
                        if (result.text.isNotBlank()) finals += result.text.trim()
                        onProgress(join(finals, partial = ""))
                    }
                    is SpeechResult.Error -> error = result.reason
                }
            }
        // Words heard before a failure (for example the microphone being taken) are still returned.
        val failure = error
        return if (failure != null && finals.isEmpty()) {
            DictationResult.Failed(failure)
        } else {
            DictationResult.Heard(finals.joinToString(" "))
        }
    }

    private fun join(finals: List<String>, partial: String): String =
        (finals + partial.trim()).filter { it.isNotEmpty() }.joinToString(" ")
}
