package dev.companion.domain.reminders

import dev.companion.domain.model.GeoPoint
import kotlin.math.asin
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
}
