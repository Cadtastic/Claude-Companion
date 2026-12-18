package dev.companion.domain.port

import dev.companion.domain.model.SpeechResult
import kotlinx.coroutines.flow.Flow

/** Speech recognition. Collecting [listen] starts capture; cancelling the collection stops it. */
public fun interface SpeechToText {
    public fun listen(): Flow<SpeechResult>
}

/** Speech synthesis. */
public interface TextToSpeech {
    /** Speaks [text] and suspends until it finishes or [stop] is called. */
    public suspend fun speak(text: String)

    public fun stop()
}
