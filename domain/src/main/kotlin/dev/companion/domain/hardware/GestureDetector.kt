package dev.companion.domain.hardware

import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.KeyMap
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns raw [ButtonInput]s into [HardwareEvent]s, adding gestures (long press,
 * double press) on top of the plain presses. Device-independent, so it is unit
 * tested here and reused by every hardware adapter.
 *
 * - PTT emits [HardwareEvent.PttDown] immediately (walkie-talkie needs zero
 *   latency), [HardwareEvent.PttLongPress] once it has been held for
 *   [KeyMap.longPressMs], and [HardwareEvent.DoublePtt] right after the
 *   [HardwareEvent.PttDown] of a second press that starts within
 *   [KeyMap.doublePressWindowMs] of the previous release. Holding the second
 *   press of a double also emits [HardwareEvent.PttLongPress] ("double and hold").
 * - [HardwareEvent.PttLongPress] is only ever emitted between a press's
 *   [HardwareEvent.PttDown] and its [HardwareEvent.PttUp].
 * - Wheel buttons emit one event per press.
 * - Repeated DOWNs without an UP (key auto-repeat) and stray UPs are ignored.
 *
 * [keyMap] is read on every press, so timing changes apply immediately without
 * losing a press that is in progress.
 */
public fun Flow<ButtonInput>.toHardwareEvents(keyMap: () -> KeyMap): Flow<HardwareEvent> = channelFlow {
    // Serialises button handling with the long-press timer, which runs in a child coroutine.
    val lock = Mutex()
    var pttDown = false
    var pressId = 0L
    // Release time of the last press that can still become the first half of a double press.
    var armedReleaseMs: Long? = null
    var currentPressIsDouble = false
    var longPressJob: Job? = null
    val held = mutableSetOf<Button>()

    collect { input ->
        lock.withLock {
            when (input.button) {
                Button.PTT ->
                    when (input.action) {
                        ButtonInput.Action.DOWN -> {
                            if (pttDown) return@withLock
                            val timing = keyMap()
                            pttDown = true
                            val thisPress = ++pressId
                            send(HardwareEvent.PttDown)
                            val armed = armedReleaseMs
                            currentPressIsDouble =
                                armed != null &&
                                input.timestampMs - armed <= timing.doublePressWindowMs
                            armedReleaseMs = null
                            if (currentPressIsDouble) send(HardwareEvent.DoublePtt)
                            longPressJob =
                                launch {
                                    delay(timing.longPressMs)
                                    lock.withLock {
                                        if (pttDown && pressId == thisPress) send(HardwareEvent.PttLongPress)
                                    }
                                }
                        }

                        ButtonInput.Action.UP -> {
                            if (!pttDown) return@withLock
                            pttDown = false
                            longPressJob?.cancel()
                            longPressJob = null
                            send(HardwareEvent.PttUp)
                            // The second half of a double does not arm another double (no triple counting).
                            armedReleaseMs = if (currentPressIsDouble) null else input.timestampMs
                        }
                    }

                Button.WHEEL_UP, Button.WHEEL_DOWN, Button.WHEEL_PRESS ->
                    when (input.action) {
                        ButtonInput.Action.DOWN -> if (held.add(input.button)) send(input.button.toWheelEvent())
                        ButtonInput.Action.UP -> held.remove(input.button)
                    }
            }
        }
    }
}

/** Fixed-timing convenience overload. */
public fun Flow<ButtonInput>.toHardwareEvents(keyMap: KeyMap): Flow<HardwareEvent> = toHardwareEvents { keyMap }

private fun Button.toWheelEvent(): HardwareEvent = when (this) {
    Button.WHEEL_UP -> HardwareEvent.WheelUp
    Button.WHEEL_DOWN -> HardwareEvent.WheelDown
    Button.WHEEL_PRESS -> HardwareEvent.WheelPress
    Button.PTT -> error("PTT is not a wheel button")
}
