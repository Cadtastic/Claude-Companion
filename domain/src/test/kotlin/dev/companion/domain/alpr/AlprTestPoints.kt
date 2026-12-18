package dev.companion.domain.alpr

import dev.companion.domain.fake.METERS_PER_DEGREE_LAT
import dev.companion.domain.model.AlprCamera
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import kotlin.math.cos

internal val ORIGIN = GeoPoint(40.0, -75.0)

/** A point [north] metres north and [east] metres east of [ORIGIN]. */
internal fun at(north: Double, east: Double = 0.0): GeoPoint = GeoPoint(
    ORIGIN.latitude + north / METERS_PER_DEGREE_LAT,
    ORIGIN.longitude + east / (METERS_PER_DEGREE_LAT * cos(Math.toRadians(ORIGIN.latitude))),
)

internal fun fix(north: Double, east: Double = 0.0, time: Long = 0L, accuracy: Float = 5f): LocationFix =
    LocationFix(at(north, east), accuracy, time)

internal fun camera(
    north: Double,
    east: Double = 0.0,
    facing: List<Double> = emptyList(),
    id: String = "node/${north.toLong()}_${east.toLong()}",
    manufacturer: String? = null,
): AlprCamera = AlprCamera(id, at(north, east), facing, manufacturer)
