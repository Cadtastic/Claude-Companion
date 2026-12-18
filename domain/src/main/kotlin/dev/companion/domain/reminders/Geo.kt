package dev.companion.domain.reminders

import dev.companion.domain.model.GeoPoint
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Spherical-Earth distances; accurate to well under 1% at geofence scales. */
public object Geo {
    /** Mean Earth radius (IUGG), in metres. */
    public const val EARTH_RADIUS_METERS: Double = 6_371_008.8

    /** Great-circle distance between [a] and [b] in metres (haversine). */
    public fun distanceMeters(a: GeoPoint, b: GeoPoint): Double {
        val lat1 = Math.toRadians(a.latitude)
        val lat2 = Math.toRadians(b.latitude)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.longitude - a.longitude)
        val h = sin(dLat / 2).let { it * it } + cos(lat1) * cos(lat2) * sin(dLon / 2).let { it * it }
        return 2 * EARTH_RADIUS_METERS * asin(min(1.0, sqrt(h)))
    }

    /** Initial bearing from [from] towards [to], in degrees clockwise from north, within [0, 360). */
    public fun bearingDegrees(from: GeoPoint, to: GeoPoint): Double {
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val dLon = Math.toRadians(to.longitude - from.longitude)
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        return normalizeDegrees(Math.toDegrees(atan2(y, x)))
    }

    /** The smaller angle between two bearings, within [0, 180]. */
    public fun angleBetweenDegrees(a: Double, b: Double): Double {
        val d = abs(normalizeDegrees(a) - normalizeDegrees(b))
        return if (d > 180.0) 360.0 - d else d
    }

    /** [degrees] wrapped into [0, 360). */
    public fun normalizeDegrees(degrees: Double): Double {
        val wrapped = degrees % 360.0
        val positive = if (wrapped < 0) wrapped + 360.0 else wrapped
        // A tiny negative value rounds up to exactly 360.0.
        return if (positive >= 360.0) 0.0 else positive
    }
}
