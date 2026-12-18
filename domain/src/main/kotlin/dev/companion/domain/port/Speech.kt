package dev.companion.domain.port

import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.SpeechResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** Speech recognition (ADR-0009). */
public fun interface SpeechToText {
    /**
     * Starts capturing when collected and keeps capturing until [awaitStop]
     * returns (for example when PTT is released). It then emits the last
     * [SpeechResult.Final], if any words were heard, and completes.
     *
     * Cancelling the collection aborts capture without a final result.
     */
    public fun listen(awaitStop: suspend () -> Unit): Flow<SpeechResult>

    /**
     * Gets ready ahead of the first [listen], for example by installing and
     * loading a model, so the start of the first utterance is not lost.
     */
    public suspend fun prepare() {}
}

/** Speech synthesis. */
public interface TextToSpeech {
    /** Speaks [text] and suspends until it finishes or [stop] is called. */
    public suspend fun speak(text: String)

    public fun stop()
}

/** Installs and tracks the on-device speech model that the configured engine needs. */
public interface SpeechModelRepository {
    public val state: StateFlow<SpeechModelState>

    /**
     * Makes sure the configured model is installed, downloading and verifying it
     * if needed, and returns the resulting state. Safe to call concurrently:
     * callers share one install.
     */
    public suspend fun ensureReady(): SpeechModelState
}
