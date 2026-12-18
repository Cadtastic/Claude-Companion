package dev.companion.data.config

import dev.companion.domain.model.PowerSettings
import dev.companion.domain.model.ReminderSettings
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class PowerLayerTest {
    private val modes = SettingsMerger.parse(
        """{ "modes": { "modes": [ { "id": "a", "name": "A", "model": "m" } ] } }""",
    )

    private fun merge(vararg json: String) =
        SettingsMerger.merge(listOf(BuiltInDefaults.layer, modes) + json.map(SettingsMerger::parse))

    @Test
    fun `missing power section uses the domain defaults`() {
        assertEquals(PowerSettings(), merge().power)
    }

    @Test
    fun `power fields override one by one`() {
        val power =
            merge(
                """{ "power": { "saverBelowPercent": 40 } }""",
                """{ "power": { "followSystemSaver": false } }""",
            ).power

        assertEquals(40, power.saverBelowPercent)
        assertFalse(power.followSystemSaver)
        assertEquals(PowerSettings().criticalBelowPercent, power.criticalBelowPercent)
    }

    @Test
    fun `inconsistent thresholds are rejected`() {
        assertFailsWith<ConfigException> {
            merge("""{ "power": { "saverBelowPercent": 5, "criticalBelowPercent": 10 } }""")
        }
    }

    @Test
    fun `still pause settings merge and validate`() {
        val reminders = merge("""{ "reminders": { "pauseWhenStill": false, "stillRadiusMeters": 50 } }""").reminders

        assertFalse(reminders.pauseWhenStill)
        assertEquals(50, reminders.stillRadiusMeters)
        assertEquals(ReminderSettings().stillAfterMs, reminders.stillAfterMs)
        assertFailsWith<ConfigException> { merge("""{ "reminders": { "stillAfterMs": 1000 } }""") }
    }

    @Test
    fun `the committed json files match the defaults`() {
        val dir = File(System.getProperty("companion.configDir"))
        val settings =
            merge(
                File(dir, "power.json").readText().let { """{ "power": $it }""" },
                File(dir, "reminders.json").readText().let { """{ "reminders": $it }""" },
            )

        assertEquals(PowerSettings(), settings.power)
        assertEquals(ReminderSettings().copy(enabled = settings.reminders.enabled), settings.reminders)
    }
}
