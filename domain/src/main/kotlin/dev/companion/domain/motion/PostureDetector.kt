package dev.companion.domain.motion

import dev.companion.domain.model.AccelerationSample
import dev.companion.domain.model.GestureSettings
import dev.companion.domain.model.MotionEvent
import dev.companion.domain.model.Posture
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Turns accelerometer samples into [Posture] changes and pick-ups (F4, ADR-0012).
 * Pure and device-independent, so every device adapter gets the same behaviour
 * and it is tested on the JVM.
 *
 * - **Resting:** the reading stays within half the pick-up thresholds of where
 *   it started for [GestureSettings.settleMs]. A rest with the screen within
 *   [GestureSettings.faceDownToleranceDegrees] of the table is [Posture.FACE_DOWN].
 * - **Lift:** from rest, a tilt beyond [GestureSettings.pickUpTiltDegrees] or an
 *   acceleration change beyond [GestureSettings.pickUpShakeMs2] makes the posture
 *   [Posture.MOVING].
 * - **Pick-up:** a lift after at least [GestureSettings.pickUpMinRestMs] of rest,
 *   confirmed once the device has moved for [GestureSettings.pickUpConfirmMs]
 *   without turning face-down or settling again.
 *
 * Not thread-safe: feed it from one coroutine.
 */
public class PostureDetector(private val settings: GestureSettings) {
    private val faceDownZ = -cos(Math.toRadians(settings.faceDownToleranceDegrees.toDouble()))
    private val liftCos = cos(Math.toRadians(settings.pickUpTiltDegrees.toDouble()))
    private val calmCos = cos(Math.toRadians(settings.pickUpTiltDegrees / 2.0))
    private val calmShake = settings.pickUpShakeMs2 / 2.0

    /** The latest posture, or null until the first rest or movement is seen. */
    public var posture: Posture? = null
        private set

    // Candidate rest: where the current calm stretch started.
    private var calmSinceMs: Long? = null
    private var calmReference: Vector? = null

    // Confirmed rest: when it started and the orientation to measure a lift against.
    private var restSinceMs = 0L
    private var restReference: Vector? = null

    // A lift that may become a pick-up.
    private var pendingPickUpSinceMs: Long? = null

    public fun update(sample: AccelerationSample): List<MotionEvent> {
        val events = mutableListOf<MotionEvent>()
        val magnitude = sqrt(
            sample.x.toDouble().squared() + sample.y.toDouble().squared() + sample.z.toDouble().squared(),
        )
        val deviation = abs(magnitude - STANDARD_GRAVITY)
        val unit =
            if (magnitude < MIN_MAGNITUDE) {
                null
            } else {
                Vector(sample.x / magnitude, sample.y / magnitude, sample.z / magnitude)
            }
        val now = sample.timestampMs

        if (isResting() && isLift(unit, deviation)) {
            if (now - restSinceMs >= settings.pickUpMinRestMs) pendingPickUpSinceMs = now
            change(Posture.MOVING, events)
            startCalm(now, unit)
            return events
        }

        checkPendingPickUp(now, unit, events)

        val reference = calmReference
        val sinceMs = calmSinceMs
        val calm =
            unit != null &&
                reference != null &&
                sinceMs != null &&
                deviation <= calmShake &&
                unit.dot(reference) >= calmCos
        if (!calm) {
            val wasTracking = reference != null
            startCalm(now, unit)
            if (wasTracking && posture == null) change(Posture.MOVING, events)
            return events
        }
        if (now - sinceMs >= settings.settleMs) settle(sinceMs, reference, events)
        return events
    }

    private fun isResting(): Boolean = posture == Posture.RESTING || posture == Posture.FACE_DOWN

    private fun isLift(unit: Vector?, deviation: Double): Boolean {
        val reference = restReference ?: return false
        return unit == null || deviation > settings.pickUpShakeMs2 || unit.dot(reference) < liftCos
    }

    private fun checkPendingPickUp(now: Long, unit: Vector?, events: MutableList<MotionEvent>) {
        val since = pendingPickUpSinceMs ?: return
        if (unit != null && unit.z <= faceDownZ) {
            // Being turned face-down, not picked up to use.
            pendingPickUpSinceMs = null
        } else if (now - since >= settings.pickUpConfirmMs) {
            pendingPickUpSinceMs = null
            events += MotionEvent.PickedUp
        }
    }

    private fun settle(sinceMs: Long, reference: Vector, events: MutableList<MotionEvent>) {
        // Set back down before the pick-up was confirmed: it was a nudge, not a pick-up.
        pendingPickUpSinceMs = null
        val settled = if (reference.z <= faceDownZ) Posture.FACE_DOWN else Posture.RESTING
        if (settled == posture) return
        restSinceMs = sinceMs
        restReference = reference
        change(settled, events)
    }

    private fun startCalm(now: Long, unit: Vector?) {
        calmSinceMs = if (unit == null) null else now
        calmReference = unit
    }

    private fun change(next: Posture, events: MutableList<MotionEvent>) {
        if (next == posture) return
        posture = next
        if (next == Posture.MOVING) restReference = null
        events += MotionEvent.PostureChanged(next)
    }

    private data class Vector(val x: Double, val y: Double, val z: Double) {
        fun dot(other: Vector): Double = x * other.x + y * other.y + z * other.z
    }

    private fun Double.squared(): Double = this * this

    public companion object {
        /** Standard gravity in m/s². */
        public const val STANDARD_GRAVITY: Double = 9.80665

        /** Below this the device is in free fall or the reading is broken; treated as movement. */
        private const val MIN_MAGNITUDE = 1.0
    }
}
