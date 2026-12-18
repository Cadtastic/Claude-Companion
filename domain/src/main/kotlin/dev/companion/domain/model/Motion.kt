package dev.companion.domain.model

/** One accelerometer reading in m/s² in the device frame (z out of the screen), on a monotonic clock. */
public data class AccelerationSample(val x: Float, val y: Float, val z: Float, val timestampMs: Long)

/** How the device is lying or moving, derived from acceleration (F4). */
public enum class Posture {
    /** Resting with the screen facing the table. */
    FACE_DOWN,

    /** Resting in any other orientation, for example on its back or in a stand. */
    RESTING,

    /** In a hand, a pocket or otherwise moving. */
    MOVING,
}

/** What the motion gesture detector reports. */
public sealed interface MotionEvent {
    public data class PostureChanged(val posture: Posture) : MotionEvent

    /** The device was resting for at least [GestureSettings.pickUpMinRestMs] and has just been lifted. */
    public data object PickedUp : MotionEvent
}

/**
 * Motion gesture settings (docs/configuration.md#gestures, ADR-0012).
 *
 * When both [faceDownQuiet] and [pickUpShowsHome] are off the accelerometer is
 * never registered.
 */
public data class GestureSettings(
    /** Face-down stops and mutes spoken answers until the device is turned over. */
    val faceDownQuiet: Boolean = true,
    /** While face-down, also turn on system Do Not Disturb (needs the user's permission). */
    val silenceNotifications: Boolean = true,
    /** Picking the device up after it has rested returns to the home card. */
    val pickUpShowsHome: Boolean = true,
    /** Requested time between accelerometer samples. Slower saves battery but reacts later. */
    val samplingPeriodMs: Long = DEFAULT_SAMPLING_PERIOD_MS,
    /** How long the sensor may batch samples before delivering them. */
    val maxReportLatencyMs: Long = DEFAULT_MAX_REPORT_LATENCY_MS,
    /** How long the device must lie still before it counts as resting or face-down. */
    val settleMs: Long = DEFAULT_SETTLE_MS,
    /** How far from flat, screen down, still counts as face-down. */
    val faceDownToleranceDegrees: Int = DEFAULT_FACE_DOWN_TOLERANCE_DEGREES,
    /** Tilt away from the resting orientation that counts as being picked up. */
    val pickUpTiltDegrees: Int = DEFAULT_PICK_UP_TILT_DEGREES,
    /** Change in acceleration (m/s²) that counts as being picked up. */
    val pickUpShakeMs2: Float = DEFAULT_PICK_UP_SHAKE_MS2,
    /** Minimum rest before a lift counts as a pick-up, so carrying the device around does not keep firing. */
    val pickUpMinRestMs: Long = DEFAULT_PICK_UP_MIN_REST_MS,
    /**
     * How long a lift must last without the screen turning to the table before it
     * counts as a pick-up. Turning the device face-down is a lift too; this delay
     * keeps it from also counting as a pick-up.
     */
    val pickUpConfirmMs: Long = DEFAULT_PICK_UP_CONFIRM_MS,
    /** Pause gestures (and lift any quiet they set) while the system battery saver is on. */
    val pauseInBatterySaver: Boolean = true,
) {
    init {
        require(samplingPeriodMs in MIN_SAMPLING_PERIOD_MS..MAX_SAMPLING_PERIOD_MS) {
            "samplingPeriodMs must be between $MIN_SAMPLING_PERIOD_MS and $MAX_SAMPLING_PERIOD_MS"
        }
        require(maxReportLatencyMs in 0..MAX_REPORT_LATENCY_MS) {
            "maxReportLatencyMs must be between 0 and $MAX_REPORT_LATENCY_MS"
        }
        require(settleMs >= samplingPeriodMs) { "settleMs must be at least samplingPeriodMs" }
        require(faceDownToleranceDegrees in 1..89) { "faceDownToleranceDegrees must be between 1 and 89" }
        require(pickUpTiltDegrees in 2..90) { "pickUpTiltDegrees must be between 2 and 90" }
        require(pickUpShakeMs2 > 0f && pickUpShakeMs2 <= MAX_PICK_UP_SHAKE_MS2) {
            "pickUpShakeMs2 must be above 0 and at most $MAX_PICK_UP_SHAKE_MS2"
        }
        require(pickUpMinRestMs >= 0) { "pickUpMinRestMs must not be negative" }
        require(pickUpConfirmMs in 0..MAX_PICK_UP_CONFIRM_MS) {
            "pickUpConfirmMs must be between 0 and $MAX_PICK_UP_CONFIRM_MS"
        }
    }

    /** Whether any gesture needs the accelerometer. */
    public val anyEnabled: Boolean get() = faceDownQuiet || pickUpShowsHome

    public companion object {
        public const val DEFAULT_SAMPLING_PERIOD_MS: Long = 200
        public const val DEFAULT_MAX_REPORT_LATENCY_MS: Long = 0
        public const val DEFAULT_SETTLE_MS: Long = 1_000
        public const val DEFAULT_FACE_DOWN_TOLERANCE_DEGREES: Int = 30
        public const val DEFAULT_PICK_UP_TILT_DEGREES: Int = 25
        public const val DEFAULT_PICK_UP_SHAKE_MS2: Float = 2.5f
        public const val DEFAULT_PICK_UP_MIN_REST_MS: Long = 5_000
        public const val DEFAULT_PICK_UP_CONFIRM_MS: Long = 600
        public const val MAX_PICK_UP_CONFIRM_MS: Long = 5_000
        public const val MIN_SAMPLING_PERIOD_MS: Long = 20
        public const val MAX_SAMPLING_PERIOD_MS: Long = 1_000
        public const val MAX_REPORT_LATENCY_MS: Long = 10_000
        public const val MAX_PICK_UP_SHAKE_MS2: Float = 20f
    }
}
