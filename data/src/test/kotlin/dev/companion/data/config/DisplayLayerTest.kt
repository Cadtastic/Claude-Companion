package dev.companion.data.config

import dev.companion.domain.model.DisplaySettings
import dev.companion.domain.model.HomeButton
import dev.companion.domain.model.SystemBars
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
    fun `home buttons, columns and system bars are read and layered`() {
        val display =
            merge(
                """{ "display": { "homeButtons": ["Settings", "duet", "dock"], "homeColumns": 3 } }""",
                """{ "display": { "systemBars": { "hideStatusBar": true } } }""",
                """{ "display": { "systemBars": { "hideNavigationBar": false } } }""",
            ).display

        assertEquals(listOf(HomeButton.SETTINGS, HomeButton.DUET, HomeButton.DOCK), display.homeButtons)
        assertEquals(3, display.homeColumns)
        assertEquals(SystemBars(hideNavigationBar = false, hideStatusBar = true), display.systemBars)
    }

    @Test
    fun `unknown, repeated or settings-less home buttons are rejected`() {
        val unknown = """{ "display": { "homeButtons": ["look", "browser", "settings"] } }"""
        assertFailsWith<ConfigException> { merge(unknown) }
        assertFailsWith<ConfigException> { merge("""{ "display": { "homeButtons": ["look", "duet"] } }""") }
        assertFailsWith<ConfigException> { merge("""{ "display": { "homeButtons": ["settings", "settings"] } }""") }
        assertFailsWith<ConfigException> { merge("""{ "display": { "homeColumns": 9 } }""") }
    }

    @Test
    fun `the committed json file matches the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings = merge(File(dir, "display.json").readText().let { """{ "display": $it }""" })

        assertEquals(DisplaySettings(), settings.display)
    }
}
