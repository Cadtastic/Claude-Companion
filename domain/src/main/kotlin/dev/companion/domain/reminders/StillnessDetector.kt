package dev.companion.domain.reminders

import dev.companion.domain.model.LocationFix

/**
 * Decides from location fixes alone whether the device has stayed put
 * (ADR-0019). The first trusted fix becomes the anchor; a fix that lands
 * further from it than [radiusMeters] plus the worse of the two accuracies
 * becomes the new anchor. Once fixes have stayed near the anchor for
 * [afterMs], the device counts as still.
 *
 * Not thread-safe; one instance per watch.
 */
public class StillnessDetector(private val radiusMeters: Int, private val afterMs: Long) {
    private var anchor: LocationFix? = null

    init {
        require(radiusMeters > 0) { "radiusMeters must be positive" }
        require(afterMs > 0) { "afterMs must be positive" }
    }

    /** Feeds one trusted fix; returns true when the device has been still for long enough. */
    public fun onFix(fix: LocationFix): Boolean {
        val start = anchor
        if (start == null || moved(start, fix) || fix.timeMillis < start.timeMillis) {
            anchor = fix
            return false
        }
        return fix.timeMillis - start.timeMillis >= afterMs
    }

    /** Forgets the anchor, for example after the device moved. */
    public fun reset() {
        anchor = null
    }

    private fun moved(from: LocationFix, to: LocationFix): Boolean {
        val tolerance = radiusMeters + maxOf(from.accuracyMeters, to.accuracyMeters)
        return Geo.distanceMeters(from.point, to.point) > tolerance
    }
}
