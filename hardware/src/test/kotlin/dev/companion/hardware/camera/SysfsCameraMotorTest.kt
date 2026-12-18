package dev.companion.hardware.camera

import dev.companion.domain.model.CameraMotorSettings
import dev.companion.domain.model.CameraPosition
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SysfsCameraMotorTest {
    private val settings = CameraMotorSettings("/sys/devices/platform/motor/orientation", "180", "90")

    @Test
    fun `writes the value for each position to the node`() = runTest {
        val node = Files.createTempFile("motor", "").toFile()
        val motor = SysfsCameraMotor(flowOf(settings), fileFor = { node }, onUnavailable = { _, _ -> })

        assertTrue(motor.move(CameraPosition.RAISED))
        assertEquals("180", node.readText())
        assertTrue(motor.move(CameraPosition.STOWED))
        assertEquals("90", node.readText())
    }

    @Test
    fun `reports false once when the node cannot be written`() = runTest {
        val unwritable = File(Files.createTempDirectory("motor").toFile(), "missing/orientation")
        val warnings = mutableListOf<String>()
        val motor =
            SysfsCameraMotor(flowOf(settings), fileFor = {
                unwritable
            }, onUnavailable = { path, _ -> warnings += path })

        assertFalse(motor.move(CameraPosition.RAISED))
        assertFalse(motor.move(CameraPosition.STOWED))
        assertEquals(listOf(settings.sysfsPath), warnings)
    }

    @Test
    fun `does nothing without motor settings`() = runTest {
        val motor = SysfsCameraMotor(flowOf(null), fileFor = { error("must not touch files") })

        assertFalse(motor.move(CameraPosition.RAISED))
    }
}
