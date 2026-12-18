package dev.companion.domain.reminders

import dev.companion.domain.fake.northOf
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StillnessDetectorTest {
    private val home = GeoPoint(47.0, 8.0)
    private val detector = StillnessDetector(radiusMeters = 100, afterMs = 300_000)

    private fun at(meters: Double, timeMs: Long, accuracy: Float = 10f): LocationFix =
        northOf(home, meters, accuracy).copy(timeMillis = timeMs)

    @Test
    fun `still once fixes stay near the anchor long enough`() {
        assertFalse(detector.onFix(at(0.0, 0)))
        assertFalse(detector.onFix(at(50.0, 120_000)))
        assertTrue(detector.onFix(at(80.0, 300_000)))
    }

    @Test
    fun `moving beyond radius plus accuracy restarts the clock`() {
        detector.onFix(at(0.0, 0))
        assertFalse(detector.onFix(at(200.0, 200_000)))
        assertFalse(detector.onFix(at(210.0, 400_000)))
        assertTrue(detector.onFix(at(220.0, 500_000)))
    }

    @Test
    fun `poor accuracy widens the tolerance`() {
        detector.onFix(at(0.0, 0, accuracy = 150f))
        assertTrue(detector.onFix(at(200.0, 300_000, accuracy = 20f)))
    }

    @Test
    fun `reset and clock going backwards start over`() {
        detector.onFix(at(0.0, 300_000))
        assertFalse(detector.onFix(at(0.0, 0)))
        detector.reset()
        assertFalse(detector.onFix(at(0.0, 600_000)))
    }
}
