package dev.companion.feature.look

import dev.companion.domain.fake.FakeCameraMotor
import dev.companion.domain.fake.FakeCameraPort
import dev.companion.domain.fake.FakeConnectivityMonitor
import dev.companion.domain.fake.FakeHardwareInput
import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryConversationRepositoryFake
import dev.companion.domain.fake.InMemoryModeSelectionStore
import dev.companion.domain.fake.InMemoryOutbox
import dev.companion.domain.fake.testSettings
import dev.companion.domain.mode.ModeDial
import dev.companion.domain.model.CameraException
import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.CameraPosition
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.LookPrompt
import dev.companion.domain.model.LookSettings
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.network.OfflineQueue
import dev.companion.domain.port.CameraPort
import dev.companion.domain.usecase.AskClaude
import dev.companion.domain.usecase.DescribeImage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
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
class LookViewModelTest {
    private val camera = FakeCameraPort()
    private val motor = FakeCameraMotor()
    private val hardware = FakeHardwareInput()
    private val llm = FakeLlmGateway(FakeLlmGateway.answer("A red mug."))
    private val settings =
        FakeSettingsRepository(
            testSettings(
                look =
                LookSettings(
                    prompts = listOf(
                        LookPrompt("what", "What?", "What is this?"),
                        LookPrompt("read", "Read", "Read it."),
                    ),
                    modeId = "deep",
                ),
            ),
        )

    private val modeSelection = InMemoryModeSelectionStore()
    private val modeDial = ModeDial(settings, modeSelection)
    private lateinit var askClaude: AskClaude

    private lateinit var viewModel: LookViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        askClaude = AskClaude(llm, InMemoryConversationRepositoryFake(), settings)
        viewModel = lookViewModel(camera)
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `start raises and opens the camera, stop closes and stows it`() = runTest {
        viewModel.start()
        assertEquals(listOf(CameraPosition.RAISED), motor.moves)
        assertEquals(1, camera.prepares)

        viewModel.stop()
        assertEquals(listOf(CameraPosition.RAISED, CameraPosition.STOWED), motor.moves)
        assertEquals(1, camera.releases)
    }

    @Test
    fun `ptt down captures and ptt up asks the selected question in the look mode`() = runTest {
        viewModel.start()

        hardware.emit(HardwareEvent.WheelDown)
        hardware.emit(HardwareEvent.PttDown)
        assertEquals(1, camera.captures)
        hardware.emit(HardwareEvent.PttUp)

        val request = llm.requests.single()
        assertEquals("test-model-deep", request.model)
        val parts = request.messages.single().content
        assertTrue(parts[0] is ContentPart.Image)
        assertEquals(ContentPart.Text("Read it."), parts[1])
        assertEquals(LookPhase.Answered, viewModel.state.value.phase)
        assertEquals("A red mug.", viewModel.state.value.answer)
    }

    @Test
    fun `without a look mode the mode picked on the dial answers`() = runTest {
        settings.settings.value = settings.settings.value.let { it.copy(look = it.look.copy(modeId = null)) }
        modeSelection.select("deep")
        assertEquals("Deep", viewModel.state.value.modeName)
        viewModel.start()

        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)

        assertEquals("test-model-deep", llm.requests.single().model)
    }

    @Test
    fun `the look mode wins over the dial and is shown`() = runTest {
        modeSelection.select("quick")

        assertEquals("Deep", viewModel.state.value.modeName)
    }

    @Test
    fun `the wheel picks prompts while aiming and scrolls once answered`() = runTest {
        viewModel.start()
        hardware.emit(HardwareEvent.WheelUp)
        assertEquals(1, viewModel.state.value.selectedIndex, "wraps around")

        val scrolls = mutableListOf<Int>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.scrollRequests.collect { scrolls += it }
        }
        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)
        hardware.emit(HardwareEvent.WheelDown)

        assertEquals(1, viewModel.state.value.selectedIndex, "selection is kept while answered")
        assertEquals(listOf(1), scrolls)

        hardware.emit(HardwareEvent.WheelPress)
        assertEquals(LookPhase.Aiming, viewModel.state.value.phase)
        assertEquals("", viewModel.state.value.answer)
    }

    @Test
    fun `a camera failure is shown and the next press retries`() = runTest {
        camera.failure = CameraException(CameraFailure.CAPTURE_FAILED)
        viewModel.start()

        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)
        assertEquals(LookPhase.Failed(LookError.Camera(CameraFailure.CAPTURE_FAILED)), viewModel.state.value.phase)
        assertTrue(llm.requests.isEmpty())

        camera.failure = null
        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)
        assertEquals(LookPhase.Answered, viewModel.state.value.phase)
    }

    @Test
    fun `a camera that cannot open is reported on start`() = runTest {
        camera.prepareFailure = CameraException(CameraFailure.NO_PERMISSION)

        viewModel.start()

        assertEquals(LookPhase.Failed(LookError.Camera(CameraFailure.NO_PERMISSION)), viewModel.state.value.phase)
    }

    @Test
    fun `in a sensitive place the camera is reported off and stowed again`() = runTest {
        camera.prepareFailure = CameraException(CameraFailure.BLOCKED_HERE)

        viewModel.start()

        assertEquals(LookPhase.Failed(LookError.Camera(CameraFailure.BLOCKED_HERE)), viewModel.state.value.phase)
        assertEquals(listOf(CameraPosition.RAISED, CameraPosition.STOWED), motor.moves)
    }

    @Test
    fun `claude errors and refusals are shown`() = runTest {
        viewModel.start()
        llm.script = listOf(ChatDelta.Failed(LlmError.Network))
        viewModel.shutterDown()
        viewModel.shutterUp()
        assertEquals(LookPhase.Failed(LookError.Claude(LlmError.Network)), viewModel.state.value.phase)

        llm.script = listOf(ChatDelta.Refused("other"))
        viewModel.shutterDown()
        viewModel.shutterUp()
        assertEquals(LookPhase.Failed(LookError.Declined("other")), viewModel.state.value.phase)
    }

    @Test
    fun `stopping mid capture cancels it and ignores buttons afterwards`() = runTest {
        camera.gate = CompletableDeferred()
        viewModel.start()
        hardware.emit(HardwareEvent.PttDown)
        assertEquals(LookPhase.Capturing, viewModel.state.value.phase)

        viewModel.stop()
        camera.gate?.complete(Unit)
        hardware.emit(HardwareEvent.PttUp)
        hardware.emit(HardwareEvent.PttDown)

        assertEquals(LookPhase.Aiming, viewModel.state.value.phase)
        assertEquals(1, camera.captures)
        assertTrue(llm.requests.isEmpty())
    }

    @Test
    fun `an unexpected camera error is shown instead of crashing`() = runTest {
        val broken = CameraPort { throw IllegalStateException("HAL went away") }
        val vm = lookViewModel(broken)
        vm.start()

        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)

        assertEquals(LookPhase.Failed(LookError.Camera(CameraFailure.CAPTURE_FAILED)), vm.state.value.phase)
    }

    @Test
    fun `each visit starts without the previous answer`() = runTest {
        viewModel.start()
        viewModel.shutterDown()
        viewModel.shutterUp()
        assertEquals(LookPhase.Answered, viewModel.state.value.phase)
        viewModel.stop()

        viewModel.start()

        assertEquals(LookPhase.Aiming, viewModel.state.value.phase)
        assertEquals("", viewModel.state.value.answer)
    }

    @Test
    fun `release without a capture does nothing`() = runTest {
        viewModel.start()
        hardware.emit(HardwareEvent.PttUp)

        assertEquals(LookPhase.Aiming, viewModel.state.value.phase)
        assertTrue(llm.requests.isEmpty())
    }

    private fun lookViewModel(cameraPort: CameraPort, queue: OfflineQueue? = null) = LookViewModel(
        cameraPort,
        motor,
        hardware,
        settings,
        modeDial,
        DescribeImage(askClaude),
        queue = queue,
        newConversationId = { "look-test" },
    )

    @Test
    fun `offline, the photo and question are queued without calling Claude`() = runTest {
        val outbox = InMemoryOutbox()
        val vm = lookViewModel(camera, OfflineQueue(outbox, FakeConnectivityMonitor(Connectivity.OFFLINE), settings))
        vm.start()

        vm.shutterDown()
        vm.shutterUp()

        assertEquals(LookPhase.Queued, vm.state.value.phase)
        assertTrue(llm.requests.isEmpty())
        val question = outbox.entries.value.single().payload as OutboxPayload.Question
        assertEquals("look-test", question.conversationId)
        assertEquals("deep", question.modeId)
        assertEquals(QuestionOrigin.LOOK, question.origin)
        assertTrue(question.message.content.first() is ContentPart.Image)
    }

    @Test
    fun `a lost connection before any answer queues the question`() = runTest {
        val outbox = InMemoryOutbox()
        val vm = lookViewModel(camera, OfflineQueue(outbox, FakeConnectivityMonitor(Connectivity.CELLULAR), settings))
        llm.script = listOf(ChatDelta.Failed(LlmError.Network))
        vm.start()

        vm.shutterDown()
        vm.shutterUp()

        assertEquals(LookPhase.Queued, vm.state.value.phase)
        assertEquals(1, outbox.entries.value.size)
    }
}
