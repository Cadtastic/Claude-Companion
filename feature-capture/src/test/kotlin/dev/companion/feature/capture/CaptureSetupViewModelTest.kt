package dev.companion.feature.capture

import dev.companion.domain.fake.FakeCaptureDestinationStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.CaptureDestinations
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.SinkType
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
class CaptureSetupViewModelTest {
    private val store =
        FakeCaptureDestinationStore(CaptureDestinations("https://hooks.example/a", "old-token", "me@example.org"))
    private val settings =
        FakeSettingsRepository(
            testSettings(capture = CaptureSettings(sinks = listOf(SinkType.LOCAL, SinkType.WEBHOOK))),
        )

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `loads saved values without revealing the token`() = runTest {
        val state = CaptureSetupViewModel(store, settings).state.value

        assertTrue(state.loaded)
        assertEquals("https://hooks.example/a", state.webhookUrl)
        assertEquals("", state.token)
        assertTrue(state.tokenSaved)
        assertEquals(listOf(SinkType.LOCAL, SinkType.WEBHOOK), state.enabledSinks)
    }

    @Test
    fun `an empty token field keeps the saved token`() = runTest {
        val viewModel = CaptureSetupViewModel(store, settings)
        viewModel.onEmail(" other@example.org ")
        viewModel.save()

        assertEquals(
            CaptureDestinations("https://hooks.example/a", "old-token", "other@example.org"),
            store.destinations.value,
        )
        assertTrue(viewModel.state.value.saved)
    }

    @Test
    fun `forget token and clearing the URL remove them`() = runTest {
        val viewModel = CaptureSetupViewModel(store, settings)
        viewModel.forgetToken()
        viewModel.save()
        assertEquals(null, store.destinations.value.webhookToken)

        viewModel.onToken("new")
        viewModel.onWebhookUrl("")
        viewModel.save()
        assertEquals(CaptureDestinations(emailTo = "me@example.org"), store.destinations.value)
    }

    @Test
    fun `invalid input is flagged and not saved`() = runTest {
        val viewModel = CaptureSetupViewModel(store, settings)
        val before = store.destinations.value

        viewModel.onWebhookUrl("http://insecure.example")
        viewModel.save()
        assertEquals(SetupProblem.WEBHOOK_URL, viewModel.state.value.problem)

        viewModel.onWebhookUrl("https://hooks.example/a")
        viewModel.onEmail("nope")
        viewModel.save()
        assertEquals(SetupProblem.EMAIL, viewModel.state.value.problem)
        assertEquals(before, store.destinations.value)
    }
}
