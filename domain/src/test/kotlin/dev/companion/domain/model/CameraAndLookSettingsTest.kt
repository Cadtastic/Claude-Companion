package dev.companion.domain.model

import dev.companion.domain.fake.testSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CameraAndLookSettingsTest {
    @Test
    fun `camera defaults suit Claude vision`() {
        val camera = CameraSettings()

        assertEquals(CameraLens.AUTO, camera.lens)
        assertEquals(1568, camera.maxLongEdgePx)
        assertEquals(0, camera.extraRotationDegrees)
    }

    @Test
    fun `camera rejects rotations that are not quarter turns`() {
        assertFailsWith<IllegalArgumentException> { CameraSettings(extraRotationDegrees = 45) }
        assertFailsWith<IllegalArgumentException> { CameraSettings(extraRotationDegrees = 360) }
    }

    @Test
    fun `camera rejects out of range size and quality`() {
        assertFailsWith<IllegalArgumentException> { CameraSettings(maxLongEdgePx = 50) }
        assertFailsWith<IllegalArgumentException> { CameraSettings(maxLongEdgePx = 8000) }
        assertFailsWith<IllegalArgumentException> { CameraSettings(jpegQuality = 0) }
    }

    @Test
    fun `motor only writes under sysfs and maps positions to values`() {
        assertFailsWith<IllegalArgumentException> { CameraMotorSettings("/data/local/tmp/x", "1", "0") }
        assertFailsWith<IllegalArgumentException> { CameraMotorSettings("/sys/../data/data/app/x", "1", "0") }
        val motor = CameraMotorSettings("/sys/devices/platform/motor/orientation", "180", "90")

        assertEquals("180", motor.valueFor(CameraPosition.RAISED))
        assertEquals("90", motor.valueFor(CameraPosition.STOWED))
    }

    @Test
    fun `look needs unique prompts`() {
        assertFailsWith<IllegalArgumentException> { LookSettings(prompts = emptyList()) }
        val prompt = LookPrompt("a", "A", "What?")
        assertFailsWith<IllegalArgumentException> { LookSettings(prompts = listOf(prompt, prompt)) }
    }

    @Test
    fun `look mode must be a defined mode`() {
        assertFailsWith<IllegalArgumentException> { testSettings(look = LookSettings(modeId = "missing")) }
        assertEquals("deep", testSettings(look = LookSettings(modeId = "deep")).look.modeId)
    }
}
