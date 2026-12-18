package dev.companion.domain.model

import kotlin.test.Test
import kotlin.test.assertFailsWith

class SpeechSettingsTest {
    private val sha = "a".repeat(64)

    @Test
    fun `an engine needs an https model URL and a pinned hash`() {
        SpeechSettings(SttEngine.VOSK, "https://models.example/m.zip", sha)
        assertFailsWith<IllegalArgumentException> { SpeechSettings(SttEngine.VOSK, "http://models.example/m.zip", sha) }
        assertFailsWith<IllegalArgumentException> { SpeechSettings(SttEngine.VOSK, "https://models.example/m.zip", "") }
        assertFailsWith<IllegalArgumentException> {
            SpeechSettings(SttEngine.VOSK, "https://models.example/m.zip", sha.uppercase())
        }
    }

    @Test
    fun `no engine needs no model`() {
        SpeechSettings(SttEngine.NONE)
    }

    @Test
    fun `rejects out of range values`() {
        assertFailsWith<IllegalArgumentException> { SpeechSettings(maxListenMs = 0) }
        assertFailsWith<IllegalArgumentException> { SpeechSettings(ttsRate = 10f) }
        assertFailsWith<IllegalArgumentException> { SpeechSettings(ttsEngine = " ") }
    }
}
