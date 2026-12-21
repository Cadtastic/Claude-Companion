package dev.companion.data.config

import dev.companion.domain.model.DisplaySettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DisplayLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing display section uses the domain defaults`() {
        assertEquals(DisplaySettings(), merge().display)
    }

    @Test
    fun `display fields override one by one and a step list replaces the whole list`() {
        val display =
            merge(
                """{ "display": { "textScaleSteps": [1.0, 1.5, 2.5] } }""",
                """{ "display": { "textScale": 1.5 } }""",
            ).display

        assertEquals(1.5f, display.textScale)
        assertEquals(listOf(1.0f, 1.5f, 2.5f), display.textScaleSteps)
    }

    @Test
    fun `a default that is not a step snaps to the nearest step`() {
        assertEquals(1.15f, merge("""{ "display": { "textScale": 1.2 } }""").display.textScale)
        assertEquals(
            1.25f,
            merge("""{ "display": { "textScaleSteps": [1.0, 1.25, 2.0] } }""").display.textScale,
        )
    }

    @Test
    fun `invalid steps are rejected`() {
        assertFailsWith<ConfigException> { merge("""{ "display": { "textScaleSteps": [] } }""") }
        assertFailsWith<ConfigException> { merge("""{ "display": { "textScaleSteps": [1.5, 1.0] } }""") }
    }

    @Test
    fun `the committed json file matches the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings = merge(File(dir, "display.json").readText().let { """{ "display": $it }""" })

        assertEquals(DisplaySettings(), settings.display)
    }
}
