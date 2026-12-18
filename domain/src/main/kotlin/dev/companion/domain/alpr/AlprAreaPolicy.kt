package dev.companion.domain.alpr

import dev.companion.domain.model.AlprArea
import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.reminders.Geo
import kotlin.math.cos
import kotlin.math.roundToLong

/** Why the cached area should be replaced. */
public enum class AreaNeed {
    /** The cached area is fine. */
    NONE,

    /** No area, or you are near or past its edge: without a download, warnings may be missed. */
    MISSING,

    /** The area covers you but is older than `refreshAfterMs`. */
    STALE,
}

/**
 * When and where to download plate-reader data (ADR-0027). The circle sent
 * to the server is centred on a grid point, not on you: anyone reading the
 * query learns only which `areaGridMeters` cell you were in. The settings
 * guarantee the snapped circle still covers you with `edgeMarginMeters` to
 * spare.
 */
public object AlprAreaPolicy {
    private const val METERS_PER_DEGREE = 111_195.0
    private const val MAX_LATITUDE = 85.0
    private const val MIN_COS = 0.01

    public fun need(area: AlprArea?, at: GeoPoint, nowMillis: Long, settings: AlprSettings): AreaNeed {
        area ?: return AreaNeed.MISSING
        if (Geo.distanceMeters(area.center, at) > area.radiusMeters - settings.edgeMarginMeters) return AreaNeed.MISSING
        val age = nowMillis - area.fetchedAtMillis
        // A clock set back far enough to make the area look new still refreshes.
        return if (age > settings.refreshAfterMs || age < 0) AreaNeed.STALE else AreaNeed.NONE
    }

    /** The grid point to download around when you are at [at]. */
    public fun centerFor(at: GeoPoint, settings: AlprSettings): GeoPoint {
        val grid = settings.areaGridMeters
        if (grid == 0) return at
        val latStep = grid / METERS_PER_DEGREE
        val lat = (snap(at.latitude, latStep)).coerceIn(-MAX_LATITUDE, MAX_LATITUDE)
        val lonStep = grid / (METERS_PER_DEGREE * cos(Math.toRadians(lat)).coerceAtLeast(MIN_COS))
        var lon = snap(at.longitude, lonStep)
        if (lon > 180.0) lon -= 360.0
        if (lon < -180.0) lon += 360.0
        return GeoPoint(lat, lon)
    }

    private fun snap(value: Double, step: Double): Double = (value / step).roundToLong() * step
}
