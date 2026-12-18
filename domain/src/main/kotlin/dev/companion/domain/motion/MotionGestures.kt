package dev.companion.domain.motion

import dev.companion.domain.model.GestureSettings
import dev.companion.domain.model.MotionEvent
import dev.companion.domain.model.Posture
import dev.companion.domain.port.Accelerometer
import dev.companion.domain.port.BatterySaver
import dev.companion.domain.port.NotificationSilencer
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Motion gestures (F4, ADR-0012): face-down makes the launcher quiet, picking
 * it up after a rest asks for the home card.
 *
 * [run] does the work and is meant to run only while the launcher is in the
 * foreground, so the sensor is off whenever the screen is. Quiet survives
 * [run] being cancelled: a device left face-down stays quiet until it is seen
 * the other way up, or gestures are turned off.
 */
public class MotionGestures(
    private val accelerometer: Accelerometer,
    private val silencer: NotificationSilencer,
    private val batterySaver: BatterySaver,
    private val settings: Flow<GestureSettings>,
) {
    private val quietState = MutableStateFlow(false)
    private val postureState = MutableStateFlow<Posture?>(null)
    private val activeState = MutableStateFlow(false)
    private val pickUpEvents =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val quietLock = Mutex()
    private var silenced = false

    /** True while spoken answers should stay silent because the device is face-down. */
    public val quiet: StateFlow<Boolean> = quietState.asStateFlow()

    /** Latest posture while the sensor is on, otherwise null. For status and debugging. */
    public val posture: StateFlow<Posture?> = postureState.asStateFlow()

    /** Whether the accelerometer is registered right now. */
    public val sensing: StateFlow<Boolean> = activeState.asStateFlow()

    /** Emits each time the device is picked up and [GestureSettings.pickUpShowsHome] is on. */
    public val pickUps: SharedFlow<Unit> = pickUpEvents.asSharedFlow()

    /**
     * Watches the sensor until cancelled, following settings and battery saver
     * changes. The sensor is registered only while a gesture is enabled, the
     * device has one, and battery saver does not pause it.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    public suspend fun run() {
        try {
            effectiveSettings().collectLatest { active ->
                postureState.value = null
                if (active == null) {
                    activeState.value = false
                    leaveQuiet()
                    return@collectLatest
                }
                if (!active.faceDownQuiet) leaveQuiet()
                if (!active.silenceNotifications) restoreNotifications()
                watch(active)
            }
        } finally {
            activeState.value = false
            postureState.value = null
        }
    }

    private suspend fun watch(active: GestureSettings) {
        val detector = PostureDetector(active)
        activeState.value = true
        accelerometer.samples(active.samplingPeriodMs, active.maxReportLatencyMs).collect { sample ->
            detector.update(sample).forEach { event -> handle(event, active) }
        }
    }

    private suspend fun handle(event: MotionEvent, active: GestureSettings) {
        when (event) {
            is MotionEvent.PostureChanged -> {
                postureState.value = event.posture
                if (event.posture == Posture.FACE_DOWN) {
                    if (active.faceDownQuiet) enterQuiet(active)
                } else {
                    leaveQuiet()
                }
            }
            MotionEvent.PickedUp -> if (active.pickUpShowsHome) pickUpEvents.tryEmit(Unit)
        }
    }

    private fun effectiveSettings(): Flow<GestureSettings?> {
        if (!accelerometer.available) return flowOf(null)
        return combine(settings, batterySaver.active) { gestures, saving ->
            gestures.takeIf { it.anyEnabled && !(saving && it.pauseInBatterySaver) }
        }.distinctUntilChanged()
    }

    private suspend fun enterQuiet(active: GestureSettings) = quietLock.withLock {
        quietState.value = true
        if (active.silenceNotifications && !silenced) silenced = silencer.silence()
    }

    private suspend fun leaveQuiet() = quietLock.withLock {
        quietState.value = false
        restoreLocked()
    }

    private suspend fun restoreNotifications() = quietLock.withLock { restoreLocked() }

    private suspend fun restoreLocked() {
        if (silenced) {
            silenced = false
            silencer.restore()
        }
    }
}
