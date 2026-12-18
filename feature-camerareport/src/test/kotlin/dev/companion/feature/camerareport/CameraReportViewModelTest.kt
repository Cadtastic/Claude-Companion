package dev.companion.feature.camerareport

import dev.companion.domain.camerareport.CameraReporter
import dev.companion.domain.camerareport.ReportBlocker
import dev.companion.domain.fake.FakeCameraMotor
import dev.companion.domain.fake.FakeCameraPort
import dev.companion.domain.fake.FakeHardwareInput
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeMapNotes
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.FakeSurveillanceIdentifier
import dev.companion.domain.fake.fixAt
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.CameraException
import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.CameraPosition
import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.Confidence
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.MapNotesError
import dev.companion.domain.model.MapNotesResult
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.model.SurveillanceAssessment
import dev.companion.domain.model.SurveillanceKind
import dev.companion.domain.port.IdentifyResult
import dev.companion.domain.speech.Dictation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class CameraReportViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val camera = FakeCameraPort()
    private val motor = FakeCameraMotor()
    private val hardware = FakeHardwareInput()
    private val identifier = FakeSurveillanceIdentifier()
    private val notes = FakeMapNotes()
    private val location = FakeLocationSource(current = fixAt(40.0, -75.0, accuracy = 6f))
    private val speech =
        FakeSpeechToText(whileListening = emptyList(), afterStop = listOf(SpeechResult.Final("flock camera")))
    private val settings =
        FakeSettingsRepository(testSettings(cameraReport = CameraReportSettings(confirmTimeoutMs = 5_000)))
    private lateinit var viewModel: CameraReportViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        val reporter = CameraReporter(identifier, notes, location, settings)
        viewModel = CameraReportViewModel(camera, motor, hardware, reporter, Dictation(speech), settings)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.press(vararg events: HardwareEvent) {
        events.forEach {
            hardware.emit(it)
            runCurrent()
        }
    }

    private val phase get() = viewModel.state.value.phase

    private fun TestScope.photograph() {
        viewModel.start()
        runCurrent()
        press(HardwareEvent.PttDown, HardwareEvent.PttUp)
    }

    @Test
    fun `start raises and opens the camera, stop stows it and drops the draft`() = runTest(dispatcher) {
        photograph()
        assertEquals(ReportPhase.Review, phase)

        viewModel.stop()
        runCurrent()

        assertEquals(listOf(CameraPosition.RAISED, CameraPosition.STOWED), motor.moves)
        assertEquals(1, camera.prepares)
        assertEquals(CameraReportUiState(), viewModel.state.value)
        assertTrue(notes.created.isEmpty())
    }

    @Test
    fun `photo, review, wheel press, PTT posts the shown text`() = runTest(dispatcher) {
        photograph()
        val draft = viewModel.state.value.draft!!
        assertTrue(draft.canPost)

        assertTrue(notes.lookups.isEmpty()) // nothing goes to the map before the person moves to post
        press(HardwareEvent.WheelPress)
        assertEquals(ReportPhase.Confirming, phase)
        assertEquals(1, notes.lookups.size)
        assertTrue(notes.created.isEmpty())

        press(HardwareEvent.PttDown)
        assertIs<ReportPhase.Posted>(phase)
        assertEquals(draft.text, notes.created.single().text)
    }

    @Test
    fun `the wheel or a timeout backs out of the question without posting`() = runTest(dispatcher) {
        photograph()
        press(HardwareEvent.WheelPress, HardwareEvent.WheelDown)
        assertEquals(ReportPhase.Review, phase)

        press(HardwareEvent.WheelPress)
        advanceTimeBy(5_001)
        assertEquals(ReportPhase.Review, phase)
        assertTrue(notes.created.isEmpty())
    }

    @Test
    fun `when Claude is unsure, holding PTT adds the person's words and unblocks posting`() = runTest(dispatcher) {
        identifier.result = IdentifyResult.Identified(SurveillanceAssessment(SurveillanceKind.UNSURE, Confidence.LOW))
        photograph()
        assertEquals(setOf(ReportBlocker.NEEDS_YOUR_WORDS), viewModel.state.value.draft!!.blockers)

        press(HardwareEvent.WheelPress)
        assertEquals(ReportPhase.Review, phase) // nothing to confirm yet

        press(HardwareEvent.PttDown)
        assertEquals(ReportPhase.Listening, phase)
        press(HardwareEvent.PttUp)

        val draft = viewModel.state.value.draft!!
        assertEquals(ReportPhase.Review, phase)
        assertTrue(draft.canPost)
        assertTrue(draft.text.contains("In my words: flock camera"))
    }

    @Test
    fun `a rough fix is retried with the wheel`() = runTest(dispatcher) {
        location.current = fixAt(40.0, -75.0, accuracy = 90f)
        photograph()
        assertEquals(setOf(ReportBlocker.ROUGH_FIX), viewModel.state.value.draft!!.blockers)

        location.current = fixAt(40.0, -75.0, accuracy = 5f)
        press(HardwareEvent.WheelPress)

        assertEquals(ReportPhase.Review, phase)
        assertTrue(viewModel.state.value.draft!!.canPost)
    }

    @Test
    fun `the wheel during a location retry goes back to the draft and keeps the person's words`() =
        runTest(dispatcher) {
            location.current = fixAt(40.0, -75.0, accuracy = 90f)
            photograph()
            press(HardwareEvent.PttDown, HardwareEvent.PttUp)
            val withWords = viewModel.state.value.draft!!
            location.current = null

            viewModel.next()
            assertEquals(ReportPhase.Locating, phase)
            viewModel.back()
            runCurrent()

            assertEquals(ReportPhase.Review, phase)
            assertEquals(withWords, viewModel.state.value.draft)
        }

    @Test
    fun `leaving while a post is in flight lets it finish and keeps the result`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        notes.createGate = gate
        photograph()
        press(HardwareEvent.WheelPress, HardwareEvent.PttDown)
        assertEquals(ReportPhase.Posting, phase)

        viewModel.stop()
        gate.complete(Unit)
        runCurrent()

        assertIs<ReportPhase.Posted>(phase)
        assertEquals(1, notes.created.size)
    }

    @Test
    fun `a failed post keeps the draft for another try`() = runTest(dispatcher) {
        notes.createResult = MapNotesResult.Failed(MapNotesError.NETWORK)
        photograph()
        press(HardwareEvent.WheelPress, HardwareEvent.PttDown)
        assertEquals(ReportPhase.Failed(ReportError.Post(MapNotesError.NETWORK)), phase)

        press(HardwareEvent.WheelPress)
        assertEquals(ReportPhase.Review, phase)

        notes.createResult = null
        press(HardwareEvent.WheelPress, HardwareEvent.PttDown)
        assertIs<ReportPhase.Posted>(phase)
    }

    @Test
    fun `a camera failure shows and the next press starts over`() = runTest(dispatcher) {
        camera.failure = CameraException(CameraFailure.CAPTURE_FAILED)
        photograph()
        assertEquals(ReportPhase.Failed(ReportError.Camera(CameraFailure.CAPTURE_FAILED)), phase)
        assertTrue(identifier.calls.isEmpty())

        press(HardwareEvent.WheelPress)
        assertEquals(ReportPhase.Aiming, phase)
        assertNull(viewModel.state.value.draft)
    }

    @Test
    fun `buttons do nothing before start`() = runTest(dispatcher) {
        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        assertEquals(ReportPhase.Aiming, phase)
        assertEquals(0, camera.captures)
    }
}
