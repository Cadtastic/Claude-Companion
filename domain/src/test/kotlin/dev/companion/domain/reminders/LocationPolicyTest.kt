package dev.companion.domain.reminders

import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.model.PowerTier
import dev.companion.domain.model.ReminderSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocationPolicyTest {
    private val settings = ReminderSettings()
    private val battery = PowerStatus(charging = false, batteryPercent = 80)

    @Test
    fun `unknown edge asks for a prompt balanced fix`() {
        val request = LocationPolicy.next(null, battery, settings)
        assertEquals(settings.minIntervalMs, request.intervalMs)
        assertEquals(FixQuality.BALANCED, request.quality)
        assertEquals(0f, request.minDistanceMeters)
    }

    @Test
    fun `near an edge it uses satellites at the shortest interval`() {
        val request = LocationPolicy.next(200.0, battery, settings)
        assertEquals(30_000, request.intervalMs)
        assertEquals(FixQuality.HIGH, request.quality)
        assertEquals(50f, request.minDistanceMeters)
    }

    @Test
    fun `far away it asks rarely and coarsely`() {
        val request = LocationPolicy.next(100_000.0, battery, settings)
        assertEquals(settings.maxIntervalMs, request.intervalMs)
        assertEquals(FixQuality.LOW_POWER, request.quality)
        assertEquals(500f, request.minDistanceMeters)
    }

    @Test
    fun `intervals snap to a ladder so small moves keep the same request`() {
        // 100 km/h: 10 km takes 360 s, half is 180 s, which rounds down to 120 s.
        assertEquals(LocationPolicy.next(10_000.0, battery, settings), LocationPolicy.next(10_400.0, battery, settings))
        assertEquals(120_000, LocationPolicy.next(10_000.0, battery, settings).intervalMs)
    }

    @Test
    fun `low battery stretches the interval and avoids satellites unless charging`() {
        val low = PowerStatus(charging = false, batteryPercent = 15)
        val request = LocationPolicy.next(200.0, low, settings)
        assertEquals(90_000, request.intervalMs)
        assertEquals(FixQuality.BALANCED, request.quality)
        val charging = LocationPolicy.next(200.0, low.copy(charging = true), settings)
        assertEquals(FixQuality.HIGH, charging.quality)
        assertTrue(charging.intervalMs < request.intervalMs)
    }

    @Test
    fun `a saver tier acts like low battery even when the level is fine`() {
        val request = LocationPolicy.next(200.0, battery, settings, PowerTier.SAVER)
        assertEquals(90_000, request.intervalMs)
        assertEquals(FixQuality.BALANCED, request.quality)
        assertEquals(
            LocationPolicy.next(200.0, battery, settings),
            LocationPolicy.next(200.0, battery, settings, PowerTier.NORMAL),
        )
    }
}
