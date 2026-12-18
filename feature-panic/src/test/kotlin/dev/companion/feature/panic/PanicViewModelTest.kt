package dev.companion.feature.panic

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakePanicFeedback
import dev.companion.domain.fake.FakePanicSender
import dev.companion.domain.fake.FakePinHasher
import dev.companion.domain.fake.FakePowerMonitor
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryPanicStore
import dev.companion.domain.model.ContactKind
import dev.companion.domain.model.PanicState
import dev.companion.domain.panic.DuressWipe
import dev.companion.domain.panic.PanicButton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class PanicViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val store = InMemoryPanicStore()
    private lateinit var scope: CoroutineScope
    private lateinit var viewModel: PanicViewModel
    private var ids = 0

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        scope = CoroutineScope(SupervisorJob() + dispatcher)
        val button =
            PanicButton(
                store = store,
                sender = FakePanicSender(),
                hasher = FakePinHasher(),
                location = FakeLocationSource(),
                power = FakePowerMonitor(),
                settings = FakeSettingsRepository(),
                feedback = FakePanicFeedback(),
                wipe = DuressWipe(emptyList()),
                scope = scope,
                now = { 0L },
                hashContext = EmptyCoroutineContext,
            )
        viewModel = PanicViewModel(button, FakeLocationSource()) { "id-${ids++}" }
    }

    @AfterEach
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `adds a valid contact and refuses an http one`() {
        viewModel.addContact("Sam", ContactKind.NTFY, "http://ntfy.sh/x", "")
        assertEquals("The address must start with https://", viewModel.message.value)
        assertEquals(0, store.setup.value.contacts.size)

        viewModel.addContact(" Sam ", ContactKind.NTFY, " https://ntfy.sh/topic ", "")

        val contact = store.setup.value.contacts.single()
        assertEquals("Sam", contact.label)
        assertEquals("https://ntfy.sh/topic", contact.url)
        assertNull(contact.token)
        assertEquals(PanicState.Idle, viewModel.state.value)
    }

    @Test
    fun `pins need a safe pin first, matching entries and different values`() {
        viewModel.setDuressPin("9999", "9999")
        assertEquals("Set a safe PIN first.", viewModel.message.value)

        viewModel.setSafePin("1234", "1235")
        assertEquals("The PINs don't match.", viewModel.message.value)

        viewModel.setSafePin("1234", "1234")
        assertNotNull(store.setup.value.safePin)

        viewModel.setDuressPin("1234", "1234")
        assertEquals("The duress PIN must differ from the safe PIN.", viewModel.message.value)
        assertNull(store.setup.value.duressPin)

        viewModel.setDuressPin("9999", "9999")
        assertNotNull(store.setup.value.duressPin)

        viewModel.setWipeOnDuress(true)
        viewModel.clearPins()
        assertNull(store.setup.value.safePin)
        assertNull(store.setup.value.duressPin)
        assertEquals(false, store.setup.value.wipeOnDuress)
    }

    @Test
    fun `start and cancel the countdown from the screen`() {
        viewModel.startAlert()
        assertEquals("Add a contact first.", viewModel.message.value)

        viewModel.addContact("Sam", ContactKind.NTFY, "https://ntfy.sh/topic", "")
        viewModel.startAlert()
        assertIs<PanicState.CountingDown>(viewModel.state.value)

        viewModel.cancelCountdown()

        assertEquals(PanicState.Idle, viewModel.state.value)
    }

    @Test
    fun `pin rules`() {
        assertEquals("Use 4 to 8 digits.", PanicViewModel.validatePin("12", "12"))
        assertEquals("Use 4 to 8 digits.", PanicViewModel.validatePin("12ab", "12ab"))
        assertNull(PanicViewModel.validatePin("123456", "123456"))
    }
}
