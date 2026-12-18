package dev.companion.domain.fake

import dev.companion.domain.model.SpeechModelState
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.port.SpeechModelRepository
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextToSpeech
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow

/**
 * Emits [whileListening] as soon as capture starts, waits for the stop signal
 * like a real microphone, then emits [afterStop].
 */
class FakeSpeechToText(
    var whileListening: List<SpeechResult> = listOf(SpeechResult.Partial("hel")),
    var afterStop: List<SpeechResult> = listOf(SpeechResult.Final("hello")),
) : SpeechToText {
    var sessions: Int = 0
        private set
    var prepared: Int = 0
        private set

    override suspend fun prepare() {
        prepared++
    }

    override fun listen(awaitStop: suspend () -> Unit): Flow<SpeechResult> = flow {
        sessions++
        whileListening.forEach { emit(it) }
        awaitStop()
        afterStop.forEach { emit(it) }
    }
}

/** Records what it was asked to say. Set [blockUntilStopped] to simulate a long utterance. */
class FakeTextToSpeech(var blockUntilStopped: Boolean = false) : TextToSpeech {
    val spoken = mutableListOf<String>()
    var stopped: Int = 0
        private set

    override suspend fun speak(text: String) {
        spoken += text
        if (blockUntilStopped) awaitCancellation()
    }

    override fun stop() {
        stopped++
    }
}

class FakeSpeechModelRepository(initial: SpeechModelState = SpeechModelState.Ready("/models/test")) :
    SpeechModelRepository {
    override val state: MutableStateFlow<SpeechModelState> = MutableStateFlow(initial)
    var ensureCalls: Int = 0
        private set

    override suspend fun ensureReady(): SpeechModelState {
        ensureCalls++
        return state.value
    }
}
