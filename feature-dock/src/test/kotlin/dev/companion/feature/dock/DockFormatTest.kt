package dev.companion.feature.dock

import dev.companion.domain.model.CalendarEvent
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DockFormatTest {
    private val zone = ZoneOffset.UTC
    private val now = Instant.parse("2026-12-18T08:05:00Z")
    private val locale = Locale.ENGLISH

    private fun at(start: String, end: String, allDay: Boolean = false) =
        CalendarEvent("x", Instant.parse(start), Instant.parse(end), allDay)

    private fun time(event: CalendarEvent, use24Hour: Boolean = true) =
        DockFormat.eventTime(event, now, zone, use24Hour, locale)

    @Test
    fun `clock and date`() {
        assertEquals("08:05", DockFormat.clock(now, zone, use24Hour = true, locale))
        assertEquals("8:05", DockFormat.clock(now, zone, use24Hour = false, locale))
        assertEquals("AM", DockFormat.meridiem(now, zone, use24Hour = false, locale))
        assertNull(DockFormat.meridiem(now, zone, use24Hour = true, locale))
        assertEquals("Friday 18 December", DockFormat.date(now, zone, locale))
    }

    @Test
    fun `event times read naturally`() {
        assertEquals("Now, until 09:00", time(at("2026-12-18T08:00:00Z", "2026-12-18T09:00:00Z")))
        assertEquals("In 25 min", time(at("2026-12-18T08:30:00Z", "2026-12-18T09:00:00Z")))
        assertEquals("14:00", time(at("2026-12-18T14:00:00Z", "2026-12-18T15:00:00Z")))
        assertEquals("2:00 PM", time(at("2026-12-18T14:00:00Z", "2026-12-18T15:00:00Z"), use24Hour = false))
        assertEquals("Tomorrow 09:00", time(at("2026-12-19T09:00:00Z", "2026-12-19T10:00:00Z")))
        assertEquals("Sunday 09:00", time(at("2026-12-20T09:00:00Z", "2026-12-20T10:00:00Z")))
        assertEquals("All day", time(at("2026-12-18T00:00:00Z", "2026-12-19T00:00:00Z", allDay = true)))
        assertEquals("Tomorrow, all day", time(at("2026-12-19T00:00:00Z", "2026-12-20T00:00:00Z", allDay = true)))
    }
}
