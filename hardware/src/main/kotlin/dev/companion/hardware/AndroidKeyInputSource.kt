package dev.companion.hardware

import android.view.KeyEvent
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.KeyMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Turns Android [KeyEvent]s into [ButtonInput]s using the configured [KeyMap]
 * (docs/configuration.md#hardware-key-map). The launcher activity forwards every
 * key event to [dispatch].
 *
 * Every key event, mapped or not, is also published on [rawKeys] so the debug
 * screen can show the key code of any physical button. That is how a new device
 * gets its key map without `adb shell getevent`.
 */
class AndroidKeyInputSource {
    private val keyMap = MutableStateFlow<KeyMap?>(null)
    private val buttonFlow = MutableSharedFlow<ButtonInput>(extraBufferCapacity = 64)
    private val rawFlow = MutableSharedFlow<RawKey>(extraBufferCapacity = 64)

    val buttons: Flow<ButtonInput> = buttonFlow
    val rawKeys: SharedFlow<RawKey> = rawFlow
    val currentKeyMap: StateFlow<KeyMap?> = keyMap.asStateFlow()

    fun updateKeyMap(map: KeyMap) {
        keyMap.value = map
    }

    /** Returns true when the event belongs to a mapped button and should not reach the system (for example volume). */
    fun dispatch(event: KeyEvent): Boolean {
        val name = KeyEvent.keyCodeToString(event.keyCode)
        val action =
            when (event.action) {
                KeyEvent.ACTION_DOWN -> ButtonInput.Action.DOWN
                KeyEvent.ACTION_UP -> ButtonInput.Action.UP
                else -> return false
            }
        if (event.repeatCount == 0) rawFlow.tryEmit(RawKey(name, event.keyCode, action))
        val button = keyMap.value?.buttonFor(name, event.keyCode.toString()) ?: return false
        // Auto-repeat DOWNs are consumed but not forwarded; the gesture detector measures holds itself.
        if (event.repeatCount == 0) buttonFlow.tryEmit(ButtonInput(button, action, event.eventTime))
        return true
    }

    /** A physical key as Android reports it. */
    data class RawKey(
        val name: String,
        val code: Int,
        val action: ButtonInput.Action,
    )
}
