package dev.companion.data.config

import dev.companion.domain.model.BriefSettings
import dev.companion.domain.model.CalendarSourceType
import dev.companion.domain.model.DockSettings
import java.io.File
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DockLayerTest {
    private val modes =
        SettingsMerger.parse(
            """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" }, { "id": "b", "name": "B", "model": "n" } ] } }""",
        )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `a missing dock section uses the domain defaults`() {
        assertEquals(DockSettings(), merge().dock)
    }

    @Test
    fun `nested sections override field by field`() {
        val dock =
            merge(
                """{ "dock": { "clock": "24h", "calendar": { "source": "ics", "maxEvents": 5 }, "brief": { "modeId": "b" } } }""",
                """{ "dock": { "calendar": { "refreshMinutes": 30 }, "dimming": { "nightStart": "", "nightEnd": "" } } }""",
            ).dock

        assertEquals(true, dock.use24HourClock)
        assertEquals(CalendarSourceType.ICS, dock.calendar.source)
        assertEquals(5, dock.calendar.maxEvents)
        assertEquals(30, dock.calendar.refreshMinutes)
        assertEquals("b", dock.brief.modeId)
        assertEquals(BriefSettings.DEFAULT_PROMPT, dock.brief.prompt)
        assertNull(dock.dimming.nightStart)
        assertNull(dock.dimming.nightEnd)
    }

    @Test
    fun `parses night hours and clock formats`() {
        val dock = merge(
            """{ "dock": { "clock": "12h", "dimming": { "nightStart": "23:30", "nightEnd": "06:15" } } }""",
        ).dock
        assertEquals(false, dock.use24HourClock)
        assertEquals(LocalTime.of(23, 30), dock.dimming.nightStart)
        assertEquals(LocalTime.of(6, 15), dock.dimming.nightEnd)
    }

    @Test
    fun `rejects unknown values`() {
        assertFailsWith<ConfigException> { merge("""{ "dock": { "calendar": { "source": "gmail" } } }""") }
        assertFailsWith<ConfigException> { merge("""{ "dock": { "clock": "25h" } }""") }
        assertFailsWith<ConfigException> { merge("""{ "dock": { "dimming": { "nightStart": "late" } } }""") }
        assertFailsWith<ConfigException> { merge("""{ "dock": { "brief": { "modeId": "missing" } } }""") }
    }

    @Test
    fun `the committed dock defaults match the built-in defaults and hold no account details`() {
        val file = File(System.getProperty("companion.configDir"), "dock.json")
        val text = file.readText()
        val dock =
            SettingsMerger.merge(
                listOf(BuiltInDefaults.layer, modes, SettingsLayer(dock = SettingsMerger.json.decodeFromString(text))),
            ).dock
        assertEquals(DockSettings(), dock)
        assertTrue(
            "url" !in text.lowercase() && "password" !in text.lowercase(),
            "dock.json must not hold account details",
        )
    }
}
