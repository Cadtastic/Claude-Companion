package dev.companion.feature.capture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.capture.VoiceCapture
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureState
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.port.CaptureInbox
import dev.companion.domain.port.HardwareInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Voice capture (F9): hold PTT and ramble, release, and the tasks and notes
 * Claude made of it appear with where they were sent. Below that, the local
 * list of earlier captures.
 *
 * - PTT is handled only while the screen is visible ([setVisible]).
 * - The wheel scrolls; a wheel press dismisses the last result.
 *
 * Plain constructor injection: the app's composition root builds this, so the
 * feature module has no DI framework dependency. [voiceCapture] receives this
 * ViewModel's scope.
 */
class CaptureViewModel(
    hardware: HardwareInput,
    private val inbox: CaptureInbox,
    private val simulator: SimulatedButtonSource,
    voiceCapture: (CoroutineScope) -> VoiceCapture,
) : ViewModel() {
    private val capture = voiceCapture(viewModelScope)

    val state: StateFlow<CaptureState> = capture.state

    /** Saved captures, newest first. */
    val recent: StateFlow<List<Capture>> =
        inbox.captures.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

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

    /** Called by the screen as it appears and disappears. Leaving stops listening; a capture already sent finishes. */
    fun setVisible(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) capture.cancel()
    }

    fun pressPtt() = simulator.press(Button.PTT, ButtonInput.Action.DOWN)

    fun releasePtt() = simulator.press(Button.PTT, ButtonInput.Action.UP)

    /** Dismisses the last result. */
    fun dismiss() = capture.reset()

    fun delete(id: String) {
        viewModelScope.launch { inbox.remove(id) }
    }

    fun clearAll() {
        viewModelScope.launch { inbox.clearAll() }
    }

    private fun onHardwareEvent(event: HardwareEvent) {
        when (event) {
            HardwareEvent.PttDown -> capture.pttDown()
            HardwareEvent.PttUp -> capture.pttUp()
            HardwareEvent.WheelUp -> mutableScroll.tryEmit(-1)
            HardwareEvent.WheelDown -> mutableScroll.tryEmit(+1)
            HardwareEvent.WheelPress -> capture.reset()
            // Long and double presses, and any newer events, belong to other features.
            else -> Unit
        }
    }

    override fun onCleared() {
        capture.cancel()
    }

    private companion object {
        const val SCROLL_BUFFER = 8
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
