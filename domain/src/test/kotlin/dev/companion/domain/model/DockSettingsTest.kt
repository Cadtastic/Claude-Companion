package dev.companion.domain.model

import dev.companion.domain.fake.testSettings
import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DockSettingsTest {
    @Test
    fun `night hours may cross midnight`() {
        val dimming = DimmingSettings(nightStart = LocalTime.of(22, 0), nightEnd = LocalTime.of(7, 0))
        assertTrue(dimming.isNight(LocalTime.of(23, 30)))
        assertTrue(dimming.isNight(LocalTime.of(6, 59)))
        assertFalse(dimming.isNight(LocalTime.of(7, 0)))
        assertFalse(dimming.isNight(LocalTime.of(12, 0)))
    }

    @Test
    fun `night hours within one day and off`() {
        val day = DimmingSettings(nightStart = LocalTime.of(13, 0), nightEnd = LocalTime.of(14, 0))
        assertTrue(day.isNight(LocalTime.of(13, 30)))
        assertFalse(day.isNight(LocalTime.of(14, 30)))
        assertFalse(DimmingSettings(nightStart = null, nightEnd = null).isNight(LocalTime.of(23, 0)))
    }

    @Test
    fun `rejects invalid values`() {
        assertFailsWith<IllegalArgumentException> { DimmingSettings(dimBrightness = 1.5f) }
        assertFailsWith<IllegalArgumentException> { DimmingSettings(nightStart = LocalTime.NOON, nightEnd = null) }
        assertFailsWith<IllegalArgumentException> { CalendarSettings(refreshMinutes = 1) }
        assertFailsWith<IllegalArgumentException> { BriefSettings(prompt = " ") }
        assertFailsWith<IllegalArgumentException> {
            testSettings(dock = DockSettings(brief = BriefSettings(modeId = "nope")))
        }
    }

    @Test
    fun `account never prints credentials`() {
        val account = CalendarAccount("https://cal.example/secret-token", "me", "hunter2")
        val text = account.toString()
        assertFalse("secret-token" in text || "hunter2" in text || "me," in text, text)
    }
}
