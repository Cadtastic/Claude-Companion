package dev.companion.domain.port

import dev.companion.domain.model.AccelerationSample
import kotlinx.coroutines.flow.Flow

/** Raw accelerometer readings (F4, ADR-0012). Posture and gesture logic live in `:domain`. */
public interface Accelerometer {
    /** False when the device has no accelerometer; [samples] then never emits. */
    public val available: Boolean

    /**
     * Registers the sensor while collected and unregisters it when the collection
     * ends, so nothing polls the sensor unless a gesture needs it.
     *
     * @param samplingPeriodMs requested time between samples; the sensor may deliver faster or slower.
     * @param maxReportLatencyMs how long the sensor hub may batch samples before waking the app. 0 delivers each one at once.
     */
    public fun samples(samplingPeriodMs: Long, maxReportLatencyMs: Long): Flow<AccelerationSample>
}

/** System "Do Not Disturb", used to silence notifications while the device lies face down (F4). */
public interface NotificationSilencer {
    /** Whether the user has allowed the launcher to change Do Not Disturb. */
    public fun hasAccess(): Boolean

    /** Opens the system screen where the user can allow Do Not Disturb access. */
    public fun requestAccess()

    /**
     * Turns Do Not Disturb on if it is off and access is granted. Returns true
     * when this call (or an earlier one not yet restored) silenced notifications.
     * Never overrides a Do Not Disturb mode the user chose. The change must be
     * remembered across process restarts, so [restore] can undo it later.
     */
    public suspend fun silence(): Boolean

    /**
     * Undoes [silence], including one made before a restart. Safe to call at any
     * time: does nothing if the launcher did not silence notifications, and keeps
     * a mode the user has chosen since.
     */
    public suspend fun restore()
}

/** The system battery saver. Gestures pause while it is on, if configured. */
public interface BatterySaver {
    /** Emits the current state on collection, then every change. */
    public val active: Flow<Boolean>
}

/**
 * A one-shot "the device started moving" signal, such as Android's
 * significant-motion sensor (ADR-0019). It runs in the sensor hub and wakes
 * the device when it fires, so waiting on it costs almost nothing.
 */
public interface MotionTrigger {
    /** False when the device has no such sensor; callers must not wait on it then. */
    public val available: Boolean

    /**
     * Suspends until the device moves, then returns. Cancelling disarms the
     * trigger. Returns at once when [available] is false.
     */
    public suspend fun awaitMotion()
}
