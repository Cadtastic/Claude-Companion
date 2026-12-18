package dev.companion.domain.alpr

import dev.companion.domain.model.AlprArea
import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.PowerTier
import dev.companion.domain.reminders.Geo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AlprPoliciesTest {
    private val settings = AlprSettings()

    @Test
    fun `no cameras means rare but usable fixes`() {
        val request = AlprFixPolicy.requestFor(null, PowerTier.NORMAL, settings)
        assertEquals(settings.maxIntervalMs, request.intervalMs)
        assertEquals(FixQuality.BALANCED, request.quality)
        assertEquals(FixQuality.BALANCED, AlprFixPolicy.requestFor(50_000.0, PowerTier.NORMAL, settings).quality)
    }

    @Test
    fun `a close camera means fast satellite fixes`() {
        val request = AlprFixPolicy.requestFor(500.0, PowerTier.NORMAL, settings)
        assertEquals(settings.minIntervalMs, request.intervalMs)
        assertEquals(FixQuality.HIGH, request.quality)
    }

    @Test
    fun `interval is half the time to reach the warning circle, snapped down`() {
        // 3,400 m away, 3,000 m to the circle at 110 km/h (30.6 m/s): 98 s, half is 49 s, snapped to 30 s.
        val request = AlprFixPolicy.requestFor(3_400.0, PowerTier.NORMAL, settings)
        assertEquals(30_000, request.intervalMs)
        assertEquals(FixQuality.BALANCED, request.quality)
    }

    @Test
    fun `saver tier stretches the interval within the limits`() {
        val normal = AlprFixPolicy.requestFor(3_400.0, PowerTier.NORMAL, settings).intervalMs
        val saver = AlprFixPolicy.requestFor(3_400.0, PowerTier.SAVER, settings).intervalMs
        assertEquals(normal * settings.saverIntervalFactor, saver)
        assertEquals(settings.maxIntervalMs, AlprFixPolicy.requestFor(null, PowerTier.SAVER, settings).intervalMs)
    }

    @Test
    fun `area is missing when absent or near its edge, stale when old`() {
        val area = AlprArea(ORIGIN, 25_000, fetchedAtMillis = 1_000, cameras = emptyList())
        assertEquals(AreaNeed.MISSING, AlprAreaPolicy.need(null, ORIGIN, 0, settings))
        assertEquals(AreaNeed.NONE, AlprAreaPolicy.need(area, at(19_000.0), 2_000, settings))
        assertEquals(AreaNeed.MISSING, AlprAreaPolicy.need(area, at(21_000.0), 2_000, settings))
        assertEquals(AreaNeed.STALE, AlprAreaPolicy.need(area, ORIGIN, 1_000 + settings.refreshAfterMs + 1, settings))
        assertEquals(AreaNeed.STALE, AlprAreaPolicy.need(area, ORIGIN, 0, settings))
    }

    @Test
    fun `download centre is a grid point near you, and nearby spots share it`() {
        val here = at(1_234.0, 2_345.0)
        val center = AlprAreaPolicy.centerFor(here, settings)
        assertTrue(Geo.distanceMeters(center, here) <= settings.areaGridMeters)
        assertEquals(center, AlprAreaPolicy.centerFor(at(1_300.0, 2_300.0), settings))
        // The snapped circle still covers you with the margin to spare.
        val area = AlprArea(center, settings.areaRadiusMeters, 0, emptyList())
        assertEquals(AreaNeed.NONE, AlprAreaPolicy.need(area, here, 1, settings))
    }

    @Test
    fun `a zero grid sends the exact centre`() {
        val exact = settings.copy(areaGridMeters = 0)
        assertEquals(ORIGIN, AlprAreaPolicy.centerFor(ORIGIN, exact))
    }

    @Test
    fun `grid snapping stays valid at the date line and near the poles`() {
        AlprAreaPolicy.centerFor(GeoPoint(10.0, 179.99), settings)
        AlprAreaPolicy.centerFor(GeoPoint(89.9, -179.99), settings)
    }

    @Test
    fun `bearings and angles`() {
        assertEquals(0.0, Geo.bearingDegrees(ORIGIN, at(100.0)), 0.5)
        assertEquals(90.0, Geo.bearingDegrees(ORIGIN, at(0.0, 100.0)), 0.5)
        assertEquals(180.0, Geo.bearingDegrees(at(100.0), ORIGIN), 0.5)
        assertEquals(20.0, Geo.angleBetweenDegrees(350.0, 10.0), 1e-9)
        assertEquals(180.0, Geo.angleBetweenDegrees(0.0, 180.0), 1e-9)
        assertEquals(350.0, Geo.normalizeDegrees(-10.0), 1e-9)
        assertEquals(0.0, Geo.normalizeDegrees(-1e-20), 1e-9)
    }
}
