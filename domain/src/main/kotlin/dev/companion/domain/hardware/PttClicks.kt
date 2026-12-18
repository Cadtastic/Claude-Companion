package dev.companion.domain.hardware

import dev.companion.domain.model.HardwareEvent
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** A whole PTT gesture, for screens where PTT is a button rather than hold-to-talk. */
public enum class PttClick {
    /** Pressed and released once, with no second press inside the double-press window. */
    SINGLE,

    /** Second press inside the double-press window. Emitted as soon as it starts. */
    DOUBLE,

    /** Held for the long-press time. Emitted while still held. */
    LONG,
}

/**
 * Turns [HardwareEvent]s from [toHardwareEvents] into exclusive [PttClick]s:
 * every PTT gesture yields exactly one click. A single press is reported only
 * after [doublePressWindowMs] has passed without a second press, so a double
 * press never also fires a single. Non-PTT events are ignored.
 */
public fun Flow<HardwareEvent>.toPttClicks(doublePressWindowMs: () -> Long): Flow<PttClick> = channelFlow {
    val lock = Mutex()
    // The current press already produced its click (DOUBLE or LONG), so its release must not add a SINGLE.
    var pressConsumed = false
    var pendingSingle: Job? = null

    collect { event ->
        lock.withLock {
            when (event) {
                HardwareEvent.PttDown -> pressConsumed = false

                HardwareEvent.DoublePtt -> {
                    pendingSingle?.cancel()
                    pendingSingle = null
                    pressConsumed = true
                    send(PttClick.DOUBLE)
                }

                HardwareEvent.PttLongPress ->
                    if (!pressConsumed) {
                        pendingSingle?.cancel()
                        pendingSingle = null
                        pressConsumed = true
                        send(PttClick.LONG)
                    }

                HardwareEvent.PttUp ->
                    if (!pressConsumed) {
                        pendingSingle?.cancel()
                        val window = doublePressWindowMs()
                        pendingSingle =
                            launch {
                                delay(window)
                                lock.withLock {
                                    pendingSingle = null
                                    send(PttClick.SINGLE)
                                }
                            }
                    }

                HardwareEvent.WheelUp, HardwareEvent.WheelDown, HardwareEvent.WheelPress -> Unit
            }
        }
    }
}
