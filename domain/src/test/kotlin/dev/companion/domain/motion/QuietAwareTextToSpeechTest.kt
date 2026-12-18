package dev.companion.domain.motion

import dev.companion.domain.fake.FakeTextToSpeech
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class QuietAwareTextToSpeechTest {
    @Test
    fun `speaks normally when not quiet`() = runTest(UnconfinedTestDispatcher()) {
        val delegate = FakeTextToSpeech()
        val tts = QuietAwareTextToSpeech(delegate, MutableStateFlow(false), backgroundScope)
        tts.speak("Hello.")
        assertEquals(listOf("Hello."), delegate.spoken)
    }

    @Test
    fun `skips speech while quiet`() = runTest(UnconfinedTestDispatcher()) {
        val delegate = FakeTextToSpeech()
        val quiet = MutableStateFlow(true)
        val tts = QuietAwareTextToSpeech(delegate, quiet, backgroundScope)
        tts.speak("Hello.")
        assertEquals(emptyList(), delegate.spoken)

        quiet.value = false
        tts.speak("Again.")
        assertEquals(listOf("Again."), delegate.spoken)
    }

    @Test
    fun `stops speech in progress when quiet starts`() = runTest(UnconfinedTestDispatcher()) {
        val delegate = FakeTextToSpeech()
        val quiet = MutableStateFlow(false)
        QuietAwareTextToSpeech(delegate, quiet, backgroundScope)
        quiet.value = true
        assertEquals(1, delegate.stopped)
    }
}
