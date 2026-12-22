package dev.companion.feature.reminders

import dev.companion.domain.fake.FakeHardwareInput
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeReminderInterpreter
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.InMemoryLocationReminderStore
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.Place
import dev.companion.domain.model.ReminderCommand
import dev.companion.domain.model.ReminderOutcome
import dev.companion.domain.model.ReminderPhase
import dev.companion.domain.model.ReminderTrigger
import dev.companion.domain.port.InterpretResult
import dev.companion.domain.reminders.HandleReminderCommand
import dev.companion.domain.reminders.ReminderBook
import dev.companion.domain.reminders.ReminderVoice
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
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class RemindersViewModelTest {
    private val hardware = FakeHardwareInput()
    private val office = Place("o", "Office", GeoPoint(1.0, 1.0), 150)
    private val store =
        InMemoryLocationReminderStore(
            ReminderBook(listOf(office), listOf(LocationReminder("r", "o", "call Sam", ReminderTrigger.ARRIVE, 0L))),
        )
    private val location = FakeLocationSource()
    private val settings = FakeSettingsRepository()
    private val stt = FakeSpeechToText()
    private val secrets = FakeSecretStore("test-key")
    private val interpreter = FakeReminderInterpreter(InterpretResult.Understood(ReminderCommand.SavePlace("gym")))

    private lateinit var viewModel: RemindersViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        viewModel =
            RemindersViewModel(hardware, store, location, SimulatedButtonSource { 0L }, secrets) { scope ->
                ReminderVoice(
                    Dictation(stt),
                    interpreter,
                    HandleReminderCommand(store, location),
                    store,
                    settings,
                    scope,
                )
            }
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `PTT works only while the screen is visible`() = runTest {
        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)
        assertEquals(0, stt.sessions)

        viewModel.setVisible(true)
        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)

        assertEquals(ReminderPhase.DONE, viewModel.state.value.phase)
        assertIs<ReminderOutcome.PlaceSaved>(viewModel.state.value.outcome)
        hardware.emit(HardwareEvent.WheelPress)
        assertEquals(ReminderPhase.IDLE, viewModel.state.value.phase)
    }

    @Test
    fun `location status refreshes when the screen appears`() {
        location.status = LocationStatus.NO_PERMISSION
        viewModel.setVisible(true)
        assertEquals(LocationStatus.NO_PERMISSION, viewModel.locationStatus.value)
        location.status = LocationStatus.READY
        viewModel.refreshLocationStatus()
        assertEquals(LocationStatus.READY, viewModel.locationStatus.value)
    }

    @Test
    fun `deleting a reminder and forgetting a place`() = runTest {
        viewModel.deleteReminder("r")
        assertTrue(store.book.value.reminders.isEmpty())
        viewModel.forgetPlace("o")
        assertTrue(store.book.value.places.isEmpty())
        viewModel.clearAll()
        assertEquals(1, store.clears)
    }

    @Test
    fun `without an api key PTT does nothing but the list can still be edited`() = runTest {
        secrets.skipApiKey()
        viewModel.setVisible(true)

        hardware.emit(HardwareEvent.PttDown)
        hardware.emit(HardwareEvent.PttUp)

        assertEquals(0, stt.sessions)
        assertEquals(ReminderPhase.IDLE, viewModel.state.value.phase)
        viewModel.deleteReminder("r")
        assertTrue(store.book.value.reminders.isEmpty())
    }
}
