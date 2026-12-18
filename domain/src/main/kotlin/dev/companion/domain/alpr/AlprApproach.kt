package dev.companion.domain.alpr

import dev.companion.domain.model.AlprAlert
import dev.companion.domain.model.AlprCamera
import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.LocationFix
import dev.companion.domain.reminders.Geo

/** Your direction of travel, worked out from two fixes, and when. */
public data class Heading(val degrees: Double, val atMillis: Long)

/**
 * What the watcher remembers between fixes: where the direction of travel
 * was last measured from, the direction itself, and which cameras have
 * already been announced. Kept in memory only.
 */
public data class AlprWatchState(
    val anchor: LocationFix? = null,
    val heading: Heading? = null,
    /** Cameras already warned about; each is forgotten once you are well past it. */
    val warned: Set<String> = emptySet(),
) {
    override fun toString(): String = "AlprWatchState(heading=${heading != null}, warned=${warned.size})"
}

/** The result of one fix: the next state, a warning if one is due, and the distance to the nearest camera. */
public data class AlprStep(val state: AlprWatchState, val alert: AlprAlert?, val nearestMeters: Double?)

/**
 * Pure approach logic for plate-reader warnings (F13, ADR-0027).
 *
 * A camera is announced once, when all of these hold:
 * - it is within `alertDistanceMeters`;
 * - it faces you: one of its mapped directions is within
 *   `facingToleranceDegrees` of the line from the camera to you. A camera
 *   with no mapped direction counts only when `alertWhenDirectionUnknown`;
 * - it is ahead: within `aheadToleranceDegrees` of your direction of travel.
 *   With no direction of travel (just started, or stopped) every camera
 *   counts as ahead, so a warning is never lost for want of a heading.
 *
 * A camera that fails a test is not remembered, so turning towards it later
 * still warns. One that was announced is forgotten once you are
 * [REARM_FACTOR] times the alert distance away, so a later pass warns again.
 */
public object AlprApproach {
    /** How far beyond the alert distance a camera must be before it can be announced again. */
    public const val REARM_FACTOR: Double = 1.5

    /** Returns null when [fix] is too inaccurate to use; the state is then unchanged. */
    public fun step(
        state: AlprWatchState,
        fix: LocationFix,
        cameras: List<AlprCamera>,
        settings: AlprSettings,
    ): AlprStep? {
        if (fix.accuracyMeters > settings.maxFixAccuracyMeters) return null
        val tracked = track(state, fix, settings)
        val heading = tracked.heading
        val accuracy = fix.accuracyMeters.toDouble()
        val warned = tracked.warned.toMutableSet()
        val due = mutableListOf<Pair<AlprAlert, Double>>()
        var nearest: Double? = null
        for (camera in cameras) {
            if (!settings.includes(camera)) continue
            val distance = Geo.distanceMeters(fix.point, camera.point)
            nearest = nearest?.coerceAtMost(distance) ?: distance
            if (camera.id in warned) {
                if (distance - accuracy > settings.alertDistanceMeters * REARM_FACTOR) warned -= camera.id
                continue
            }
            if (distance > settings.alertDistanceMeters) continue
            val facing = facing(camera, fix, settings) ?: continue
            if (!isAhead(camera, fix, heading, distance, settings)) continue
            due += AlprAlert(camera, distance, facing) to distance
        }
        if (due.isEmpty()) return AlprStep(tracked.copy(warned = warned), null, nearest)
        due.forEach { warned += it.first.camera.id }
        val first = due.minBy { it.second }.first
        return AlprStep(tracked.copy(warned = warned), first.copy(count = due.size), nearest)
    }

    /**
     * True when the camera faces you, false when its direction is unknown
     * and that is allowed, null when it should not be announced.
     */
    private fun facing(camera: AlprCamera, fix: LocationFix, settings: AlprSettings): Boolean? {
        if (camera.facing.isEmpty()) return if (settings.alertWhenDirectionUnknown) false else null
        val towardsYou = Geo.bearingDegrees(camera.point, fix.point)
        val faces = camera.facing.any { Geo.angleBetweenDegrees(it, towardsYou) <= settings.facingToleranceDegrees }
        return if (faces) true else null
    }

    private fun isAhead(
        camera: AlprCamera,
        fix: LocationFix,
        heading: Heading?,
        distance: Double,
        settings: AlprSettings,
    ): Boolean {
        heading ?: return true
        // Right on top of it the bearing is noise: count it.
        if (distance <= fix.accuracyMeters + ON_TOP_METERS) return true
        val towardsCamera = Geo.bearingDegrees(fix.point, camera.point)
        return Geo.angleBetweenDegrees(towardsCamera, heading.degrees) <= settings.aheadToleranceDegrees
    }

    /**
     * Updates the direction of travel. A new heading needs a move of at
     * least `minHeadingMoveMeters` and more than both fixes' errors, so GPS
     * drift while standing still never invents one. A heading older than
     * `headingStaleMs` is dropped.
     */
    internal fun track(state: AlprWatchState, fix: LocationFix, settings: AlprSettings): AlprWatchState {
        val anchor = state.anchor ?: return state.copy(anchor = fix, heading = null)
        val moved = Geo.distanceMeters(anchor.point, fix.point)
        val needed =
            maxOf(settings.minHeadingMoveMeters.toDouble(), (anchor.accuracyMeters + fix.accuracyMeters).toDouble())
        if (moved >= needed) {
            return state.copy(
                anchor = fix,
                heading = Heading(Geo.bearingDegrees(anchor.point, fix.point), fix.timeMillis),
            )
        }
        val heading = state.heading?.takeIf { fix.timeMillis - it.atMillis <= settings.headingStaleMs }
        // Stopped for a while: start measuring again from here.
        val nextAnchor = if (heading == null &&
            fix.timeMillis - anchor.timeMillis > settings.headingStaleMs
        ) {
            fix
        } else {
            anchor
        }
        return state.copy(anchor = nextAnchor, heading = heading)
    }

    private const val ON_TOP_METERS = 20.0
}
