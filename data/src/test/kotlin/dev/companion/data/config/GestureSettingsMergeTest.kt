package dev.companion.data.config

import dev.companion.domain.model.GestureSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GestureSettingsMergeTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    @Test
    fun `gestures use the built-in defaults unless configured`() {
        val settings = SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes))

        assertEquals(GestureSettings(), settings.gestures)
    }

    @Test
    fun `gesture fields merge field by field`() {
        val repo = SettingsMerger.parse("""{ "gestures": { "samplingPeriodMs": 100, "pickUpMinRestMs": 8000 } }""")
        val device = SettingsMerger.parse("""{ "gestures": { "pickUpShowsHome": false, "pickUpShakeMs2": 3.5 } }""")

        val gestures = SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes, repo, device)).gestures

        assertEquals(100, gestures.samplingPeriodMs)
        assertEquals(8000, gestures.pickUpMinRestMs)
        assertEquals(3.5f, gestures.pickUpShakeMs2)
        assertFalse(gestures.pickUpShowsHome)
        assertTrue(gestures.faceDownQuiet)
    }

    @Test
    fun `turning both gestures off means no sensor`() {
        val off = SettingsMerger.parse("""{ "gestures": { "faceDownQuiet": false, "pickUpShowsHome": false } }""")

        assertFalse(SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes, off)).gestures.anyEnabled)
    }

    @Test
    fun `out of range values are rejected`() {
        val tooFast = SettingsMerger.parse("""{ "gestures": { "samplingPeriodMs": 1 } }""")

        assertFailsWith<ConfigException> { SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes, tooFast)) }
    }
}
