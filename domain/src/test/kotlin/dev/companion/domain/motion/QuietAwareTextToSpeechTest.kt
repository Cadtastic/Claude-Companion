package dev.companion.domain.motion

import dev.companion.domain.fake.FakeTextToSpeech
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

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
    fun `cancels speech that is still starting when quiet begins`() = runTest(UnconfinedTestDispatcher()) {
        val delegate = FakeTextToSpeech(blockUntilStopped = true)
        val quiet = MutableStateFlow(false)
        val tts = QuietAwareTextToSpeech(delegate, quiet, backgroundScope)
        val job = launch { tts.speak("Long answer.") }
        assertTrue(job.isActive)
        quiet.value = true
        assertTrue(job.isCompleted)
        assertFalse(job.isCancelled)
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
