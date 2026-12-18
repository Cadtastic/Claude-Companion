package dev.companion.domain.fake

import dev.companion.domain.model.SpeechResult
import dev.companion.domain.port.SpeechToText
import dev.companion.domain.port.TextToSpeech
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow

class FakeSpeechToText(var results: List<SpeechResult> = listOf(SpeechResult.Final("hello"))) : SpeechToText {
    override fun listen(): Flow<SpeechResult> = results.asFlow()
}

class FakeTextToSpeech : TextToSpeech {
    val spoken = mutableListOf<String>()
    var stopped: Int = 0
        private set

    override suspend fun speak(text: String) {
        spoken += text
    }

    override fun stop() {
        stopped++
    }
}
