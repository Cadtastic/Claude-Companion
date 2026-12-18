package dev.companion.domain.panic

import dev.companion.domain.model.HardwareEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Emits once when PTT goes down [presses] times within [windowMs] (F17,
 * ADR-0023). Rapid repeated presses are something nobody does by accident or
 * in a pocket, unlike a long press or a double press, which other features
 * already use. After firing, the count starts again from zero, so a sixth
 * press never fires a second time.
 *
 * [presses] and [windowMs] are read at each press, so a changed setting
 * applies at once; [now] is a monotonic clock in milliseconds.
 */
public fun Flow<HardwareEvent>.panicPresses(presses: () -> Int, windowMs: () -> Long, now: () -> Long): Flow<Unit> =
    flow {
        val downs = ArrayDeque<Long>()
        collect { event ->
            when (event) {
                HardwareEvent.PttDown -> {
                    val at = now()
                    val window = windowMs()
                    val needed = presses()
                    downs.addLast(at)
                    while (downs.isNotEmpty() && at - downs.first() > window) downs.removeFirst()
                    while (downs.size > needed) downs.removeFirst()
                    if (downs.size >= needed) {
                        downs.clear()
                        emit(Unit)
                    }
                }
                // The wheel is how a countdown is cancelled, so touching it also forgets presses made so far.
                HardwareEvent.WheelPress, HardwareEvent.WheelUp, HardwareEvent.WheelDown -> downs.clear()
                HardwareEvent.PttUp, HardwareEvent.PttLongPress, HardwareEvent.DoublePtt -> Unit
            }
        }
    }
