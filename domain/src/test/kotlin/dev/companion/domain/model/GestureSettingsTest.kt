package dev.companion.domain.model

import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GestureSettingsTest {
    @Test
    fun `defaults are valid and enabled`() {
        assertTrue(GestureSettings().anyEnabled)
    }

    @Test
    fun `both gestures off is not enabled`() {
        assertFalse(GestureSettings(faceDownQuiet = false, pickUpShowsHome = false).anyEnabled)
    }

    @Test
    fun `invalid values are rejected`() {
        assertFailsWith<IllegalArgumentException> { GestureSettings(samplingPeriodMs = 5) }
        assertFailsWith<IllegalArgumentException> { GestureSettings(settleMs = 100, samplingPeriodMs = 200) }
        assertFailsWith<IllegalArgumentException> { GestureSettings(faceDownToleranceDegrees = 90) }
        assertFailsWith<IllegalArgumentException> { GestureSettings(pickUpTiltDegrees = 1) }
        assertFailsWith<IllegalArgumentException> { GestureSettings(pickUpShakeMs2 = 0f) }
        assertFailsWith<IllegalArgumentException> { GestureSettings(pickUpMinRestMs = -1) }
        assertFailsWith<IllegalArgumentException> { GestureSettings(maxReportLatencyMs = 60_000) }
        assertFailsWith<IllegalArgumentException> { GestureSettings(pickUpConfirmMs = 10_000) }
    }
}
