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
 *   confirmed after [GestureSettings.pickUpConfirmMs] if the device kept moving
 *   or is held away from where it rested, and was not turned onto its face.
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
    private var pending: PendingPickUp? = null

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

        val liftReference = restReference
        if (isResting() && liftReference != null && isLift(unit, deviation, liftReference)) {
            pending =
                if (now - restSinceMs >= settings.pickUpMinRestMs) {
                    PendingPickUp(now, liftReference, fromFaceDown = posture == Posture.FACE_DOWN)
                } else {
                    null
                }
            change(Posture.MOVING, events)
            startCalm(now, unit)
            return events
        }

        val reference = calmReference
        val sinceMs = calmSinceMs
        val calm =
            unit != null &&
                reference != null &&
                sinceMs != null &&
                deviation <= calmShake &&
                unit.dot(reference) >= calmCos
        checkPendingPickUp(now, unit, calm, events)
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

    private fun isLift(unit: Vector?, deviation: Double, reference: Vector): Boolean =
        unit == null || deviation > settings.pickUpShakeMs2 || unit.dot(reference) < liftCos

    /**
     * Confirms or drops a pending pick-up. A lift counts once [GestureSettings.pickUpConfirmMs]
     * has passed and the device is either still moving or held away from where it rested. A
     * bump that leaves it where it was is not a pick-up; neither is turning a face-up device
     * onto its face.
     */
    private fun checkPendingPickUp(now: Long, unit: Vector?, calm: Boolean, events: MutableList<MotionEvent>) {
        val lift = pending ?: return
        if (!calm) lift.moved = true
        if (!lift.fromFaceDown && unit != null && unit.z <= faceDownZ) {
            pending = null
            return
        }
        if (now - lift.sinceMs < settings.pickUpConfirmMs) return
        val awayFromRest = unit == null || unit.dot(lift.restReference) < liftCos
        if (lift.moved || awayFromRest) {
            pending = null
            events += MotionEvent.PickedUp
        }
    }

    private fun settle(sinceMs: Long, reference: Vector, events: MutableList<MotionEvent>) {
        // Set back down before the pick-up was confirmed: it was a nudge, not a pick-up.
        pending = null
        val settled = if (reference.z <= faceDownZ) Posture.FACE_DOWN else Posture.RESTING
        // Measure the next lift from where it lies now, so small nudges do not add up.
        restReference = reference
        if (settled == posture) return
        restSinceMs = sinceMs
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

    private class PendingPickUp(val sinceMs: Long, val restReference: Vector, val fromFaceDown: Boolean) {
        /** Whether the device kept moving after the lift, rather than one bump. */
        var moved: Boolean = false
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
