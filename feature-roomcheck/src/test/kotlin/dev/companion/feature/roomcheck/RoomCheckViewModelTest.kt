package dev.companion.feature.roomcheck

import dev.companion.domain.fake.FakeHardwareInput
import dev.companion.domain.fake.FakeLanDiscovery
import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeWifiScanner
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.RoomCheckSettings
import dev.companion.domain.model.WifiNetwork
import dev.companion.domain.model.WifiScan
import dev.companion.domain.model.WifiScanStatus
import dev.companion.domain.model.WifiSecurity
import dev.companion.domain.roomcheck.ExplainRoomReport
import dev.companion.domain.roomcheck.RunRoomCheck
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RoomCheckViewModelTest {
    private val hardware = FakeHardwareInput()
    private val settings = FakeSettingsRepository(testSettings())
    private val wifi =
        FakeWifiScanner(
            WifiScan(
                WifiScanStatus.FRESH,
                listOf(
                    WifiNetwork("Inn", "02:00:00:00:00:01", WifiSecurity.PERSONAL, -60, 2412),
                    WifiNetwork("Inn", "02:00:00:00:00:02", WifiSecurity.OPEN, -50, 2412),
                ),
            ),
        )
    private val lan = FakeLanDiscovery()
    private val secrets = FakeSecretStore("test-key")
    private val llm = FakeLlmGateway(FakeLlmGateway.answer("Use mobile data."))

    private lateinit var viewModel: RoomCheckViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel =
            RoomCheckViewModel(
                hardware,
                RunRoomCheck(wifi, lan, settings),
                ExplainRoomReport(llm, settings),
                settings,
                secrets,
            )
        viewModel.setVisible(true)
    }

    @AfterEach
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `PTT runs a check and Claude's explanation follows the findings`() = runTest {
        hardware.emit(HardwareEvent.PttDown)

        val done = assertIs<RoomCheckState.Done>(viewModel.state.value)
        assertEquals(1, done.report.findings.size)
        assertEquals(Explanation.Ready("Use mobile data."), done.explanation)
        assertEquals(1, llm.requests.size)
    }

    @Test
    fun `explanations can be turned off`() = runTest {
        settings.settings.value = testSettings().copy(roomCheck = RoomCheckSettings(explainWithClaude = false))

        viewModel.check()

        assertEquals(Explanation.Off, assertIs<RoomCheckState.Done>(viewModel.state.value).explanation)
        assertTrue(llm.requests.isEmpty())
    }

    @Test
    fun `without an api key the check still runs and nothing is explained`() = runTest {
        secrets.skipApiKey()

        viewModel.check()

        val done = assertIs<RoomCheckState.Done>(viewModel.state.value)
        assertEquals(1, done.report.findings.size)
        assertEquals(Explanation.Off, done.explanation)
        assertTrue(llm.requests.isEmpty())
    }

    @Test
    fun `a failed explanation keeps the findings`() = runTest {
        llm.script = listOf(ChatDelta.Failed(LlmError.Network))

        viewModel.check()

        val done = assertIs<RoomCheckState.Done>(viewModel.state.value)
        assertEquals(1, done.report.findings.size)
        assertEquals(Explanation.Failed(ExplanationFailure.Llm(LlmError.Network)), done.explanation)
    }

    @Test
    fun `hidden screens ignore PTT`() = runTest {
        viewModel.setVisible(false)

        hardware.emit(HardwareEvent.PttDown)

        assertEquals(RoomCheckState.Idle, viewModel.state.value)
        assertTrue(wifi.timeouts.isEmpty())
    }
}
