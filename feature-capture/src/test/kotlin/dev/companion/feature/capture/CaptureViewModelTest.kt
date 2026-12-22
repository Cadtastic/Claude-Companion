package dev.companion.feature.capture

import dev.companion.domain.capture.LocalListSink
import dev.companion.domain.capture.VoiceCapture
import dev.companion.domain.fake.FakeCaptureOrganizer
import dev.companion.domain.fake.FakeHardwareInput
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.InMemoryCaptureInbox
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.model.CapturePhase
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.speech.Dictation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CaptureViewModelTest {
    private val hardware = FakeHardwareInput()
    private val inbox = InMemoryCaptureInbox()
    private val settings = FakeSettingsRepository()
    private val stt = FakeSpeechToText()
    private val organizer = FakeCaptureOrganizer()

    private lateinit var viewModel: CaptureViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel =
            CaptureViewModel(hardware, inbox, SimulatedButtonSource { 0L }) { scope ->
                VoiceCapture(
                    Dictation(stt),
                    organizer,
                    listOf(LocalListSink(inbox, settings)),
                    inbox,
                    settings,
                    FakeSecretStore("test-key"),
                    scope,
                )
            }
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `PTT captures only while the screen is visible`() = runTest {
        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)
        assertEquals(0, stt.sessions)

        viewModel.setVisible(true)
        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)

        assertEquals(CapturePhase.DONE, viewModel.state.value.phase)
        assertEquals("Buy milk", inbox.captures.value.single().items.single().title)
    }

    @Test
    fun `a wheel press dismisses the result`() = runTest {
        viewModel.setVisible(true)
        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)

        hardware.emit(HardwareEvent.WheelPress)

        assertEquals(CapturePhase.IDLE, viewModel.state.value.phase)
    }

    @Test
    fun `leaving while listening abandons the capture`() = runTest {
        viewModel.setVisible(true)
        hardware.emit(HardwareEvent.PttDown)
        assertEquals(CapturePhase.LISTENING, viewModel.state.value.phase)

        viewModel.setVisible(false)

        assertEquals(CapturePhase.IDLE, viewModel.state.value.phase)
        assertTrue(organizer.calls.isEmpty())
    }

    @Test
    fun `delete and clear all reach the local list`() = runTest {
        viewModel.setVisible(true)
        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)
        val id = inbox.captures.value.single().id

        viewModel.delete(id)
        assertTrue(inbox.captures.value.isEmpty())

        viewModel.clearAll()
        assertEquals(1, inbox.clears)
    }
}
