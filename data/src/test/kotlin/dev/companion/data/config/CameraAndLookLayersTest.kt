package dev.companion.data.config

import dev.companion.domain.model.CameraLens
import dev.companion.domain.model.CameraPosition
import dev.companion.domain.model.LookSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CameraAndLookLayersTest {
    private val modes =
        SettingsMerger.parse(
            """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" }, { "id": "b", "name": "B", "model": "n" } ] } }""",
        )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing camera and look sections use the domain defaults`() {
        val settings = merge()

        assertEquals(CameraLens.AUTO, settings.camera.lens)
        assertNull(settings.camera.motor)
        assertEquals(LookSettings.DEFAULT_PROMPTS, settings.look.prompts)
        assertNull(settings.look.modeId)
    }

    @Test
    fun `camera fields override one by one, motor included`() {
        val settings =
            merge(
                """{ "camera": { "lens": "front", "motor": { "sysfsPath": "/sys/m", "raisedValue": "1", "stowedValue": "0" } } }""",
                """{ "camera": { "extraRotationDegrees": 180, "motor": { "raisedValue": "2" } } }""",
            )

        assertEquals(CameraLens.FRONT, settings.camera.lens)
        assertEquals(180, settings.camera.extraRotationDegrees)
        val motor = assertNotNull(settings.camera.motor)
        assertEquals("2", motor.valueFor(CameraPosition.RAISED))
        assertEquals("0", motor.valueFor(CameraPosition.STOWED))
    }

    @Test
    fun `an empty motor path turns the motor off`() {
        val settings =
            merge(
                """{ "camera": { "motor": { "sysfsPath": "/sys/m", "raisedValue": "1", "stowedValue": "0" } } }""",
                """{ "camera": { "motor": { "sysfsPath": "" } } }""",
            )

        assertNull(settings.camera.motor)
    }

    @Test
    fun `a look prompt list replaces the previous one and a blank mode means default`() {
        val settings =
            merge(
                """{ "look": { "modeId": "b" } }""",
                """{ "look": { "modeId": " ", "prompts": [ { "id": "x", "label": "X", "question": "Why?" } ] } }""",
            )

        assertEquals(listOf("x"), settings.look.prompts.map { it.id })
        assertNull(settings.look.modeId)
    }

    @Test
    fun `invalid camera and look values are ConfigExceptions`() {
        assertFailsWith<ConfigException> { merge("""{ "camera": { "lens": "sideways" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "camera": { "extraRotationDegrees": 45 } }""") }
        assertFailsWith<ConfigException> { merge("""{ "camera": { "motor": { "sysfsPath": "/data/x" } } }""") }
        assertFailsWith<ConfigException> { merge("""{ "look": { "modeId": "missing" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "look": { "prompts": [] } }""") }
    }

    @Test
    fun `committed camera and look defaults load`() = runTest {
        val dir = System.getProperty("companion.configDir")
        val source = ConfigSource { name -> File(dir, name).takeIf { it.exists() }?.readText() }
        val overrides =
            object : SettingsOverrideStore {
                override val overrides = flowOf<String?>(null)

                override suspend fun save(json: String) = Unit
            }

        val settings = LayeredSettingsRepository(source, overrides).settings.first()

        assertEquals(LookSettings.DEFAULT_PROMPTS.map { it.id }, settings.look.prompts.map { it.id })
        assertNotNull(settings.camera.motor, "the R1 motor node is configured by default")
    }
}
