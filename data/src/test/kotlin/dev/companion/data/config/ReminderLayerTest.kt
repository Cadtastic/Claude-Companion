package dev.companion.data.config

import dev.companion.domain.model.ReminderSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ReminderLayerTest {
    private val modes =
        SettingsMerger.parse(
            """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" }, { "id": "b", "name": "B", "model": "n" } ] } }""",
        )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing section uses the domain defaults`() {
        assertEquals(ReminderSettings(), merge().reminders)
    }

    @Test
    fun `committed reminders json matches the domain defaults`() {
        val text = File(System.getProperty("companion.configDir"), "reminders.json").readText()
        assertEquals(ReminderSettings(), merge("""{ "reminders": $text }""").reminders)
    }

    @Test
    fun `fields override one by one`() {
        val reminders =
            merge(
                """{ "reminders": { "modeId": "b", "defaultRadiusMeters": 300, "speak": false } }""",
                """{ "reminders": { "defaultRadiusMeters": 80, "lowBatteryPercent": 30 } }""",
            ).reminders
        assertEquals("b", reminders.modeId)
        assertEquals(80, reminders.defaultRadiusMeters)
        assertEquals(30, reminders.lowBatteryPercent)
        assertEquals(false, reminders.speak)
    }

    @Test
    fun `empty mode id means the default mode`() {
        assertNull(merge("""{ "reminders": { "modeId": " " } }""").reminders.modeId)
    }

    @Test
    fun `invalid values and unknown modes fail loudly`() {
        assertFailsWith<ConfigException> { merge("""{ "reminders": { "defaultRadiusMeters": 5 } }""") }
        assertFailsWith<ConfigException> {
            merge("""{ "reminders": { "minIntervalMs": 60000, "maxIntervalMs": 1000 } }""")
        }
        assertFailsWith<ConfigException> { merge("""{ "reminders": { "modeId": "nope" } }""") }
    }
}
