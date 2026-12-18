package dev.companion.hardware.camera

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CaptureGeometryTest {
    @Test
    fun `adds the configured correction to the sensor rotation`() {
        assertEquals(90, CaptureGeometry.totalRotation(90, 0))
        assertEquals(270, CaptureGeometry.totalRotation(90, 180))
        assertEquals(0, CaptureGeometry.totalRotation(270, 90))
        assertEquals(180, CaptureGeometry.totalRotation(0, 180))
    }

    @Test
    fun `rejects rotations that are not quarter turns`() {
        assertFailsWith<IllegalArgumentException> { CaptureGeometry.totalRotation(45, 0) }
    }

    @Test
    fun `only ever scales down, to the long edge limit`() {
        assertEquals(1f, CaptureGeometry.scaleFor(1280, 960, 1568))
        assertEquals(0.49f, CaptureGeometry.scaleFor(3200, 2400, 1568))
        assertEquals(0.5f, CaptureGeometry.scaleFor(1000, 2000, 1000))
    }

    @Test
    fun `output size swaps sides for quarter turns`() {
        assertEquals(1568 to 1176, CaptureGeometry.outputSize(3200, 2400, 0, 0.49f))
        assertEquals(1176 to 1568, CaptureGeometry.outputSize(3200, 2400, 90, 0.49f))
        assertEquals(1568 to 1176, CaptureGeometry.outputSize(3200, 2400, 180, 0.49f))
    }
}
