package dev.companion.feature.reminders

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.ReminderVoiceState
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.hasKey
import dev.companion.domain.reminders.ReminderBook
import dev.companion.domain.reminders.ReminderVoice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Location reminders (F11): hold PTT and say "when I get to the office,
 * remind me to call Sam", or "remember this place as the gym". Below that,
 * the saved places and their reminders.
 *
 * - PTT is handled only while the screen is visible ([setVisible]).
 * - The wheel scrolls; a wheel press dismisses the last result.
 *
 * Plain constructor injection: the app's composition root builds this, so the
 * feature module has no DI framework dependency. [reminderVoice] receives this
 * ViewModel's scope.
 */
class RemindersViewModel(
    hardware: HardwareInput,
    private val store: LocationReminderStore,
    private val location: LocationSource,
    private val simulator: SimulatedButtonSource,
    apiKey: ApiKeyStatus,
    reminderVoice: (CoroutineScope) -> ReminderVoice,
) : ViewModel() {
    private val voice = reminderVoice(viewModelScope)

    val state: StateFlow<ReminderVoiceState> = voice.state

    val book: StateFlow<ReminderBook> =
        store.book.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ReminderBook())

    /** Claude reads spoken requests, so without an API key (ADR-0030) the list can only be viewed and deleted. */
    val canTalk: StateFlow<Boolean> = apiKey.hasKey.stateIn(viewModelScope, SharingStarted.Eagerly, true)

    private val mutableStatus = MutableStateFlow(location.status())

    /** Whether location can be used; refreshed each time the screen appears and after a permission answer. */
    val locationStatus: StateFlow<LocationStatus> = mutableStatus.asStateFlow()

    private val mutableScroll = MutableSharedFlow<Int>(extraBufferCapacity = SCROLL_BUFFER)

    /** +1 to scroll down one step, -1 to scroll up. */
    val scrollRequests: SharedFlow<Int> = mutableScroll.asSharedFlow()

    private var visible = false

    init {
        viewModelScope.launch {
            hardware.events.collect { event ->
                if (visible) onHardwareEvent(event)
            }
        }
    }

    /** Called by the screen as it appears and disappears. Leaving stops listening; a request already made finishes. */
    fun setVisible(isVisible: Boolean) {
        visible = isVisible
        if (isVisible) refreshLocationStatus() else voice.cancel()
    }

    fun refreshLocationStatus() {
        mutableStatus.value = location.status()
    }

    fun pressPtt() = simulator.press(Button.PTT, ButtonInput.Action.DOWN)

    fun releasePtt() = simulator.press(Button.PTT, ButtonInput.Action.UP)

    fun dismiss() = voice.reset()

    fun deleteReminder(id: String) {
        viewModelScope.launch { store.update { it.removeReminders(setOf(id)) } }
    }

    fun forgetPlace(id: String) {
        viewModelScope.launch { store.update { it.removePlace(id) } }
    }

    fun clearAll() {
        viewModelScope.launch { store.clearAll() }
    }

    private fun onHardwareEvent(event: HardwareEvent) {
        when (event) {
            HardwareEvent.PttDown -> if (canTalk.value) voice.pttDown()
            HardwareEvent.PttUp -> voice.pttUp()
            HardwareEvent.WheelUp -> mutableScroll.tryEmit(-1)
            HardwareEvent.WheelDown -> mutableScroll.tryEmit(+1)
            HardwareEvent.WheelPress -> voice.reset()
            // Long and double presses, and any newer events, belong to other features.
            else -> Unit
        }
    }

    override fun onCleared() {
        voice.cancel()
    }

    private companion object {
        const val SCROLL_BUFFER = 8
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
