package dev.companion.data.calendar

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class IcsParserTest {
    private val zone = ZoneId.of("America/New_York")
    private val from = Instant.parse("2026-12-18T12:00:00Z") // 07:00 in New York
    private val until = from.plusSeconds(3 * 24 * 3600)

    private fun ics(vararg events: String) = (
        listOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//test//EN") +
            events.flatMap { it.trimIndent().lines() } +
            "END:VCALENDAR"
        ).joinToString("\r\n")

    @Test
    fun `reads single events with time zones, UTC and floating times`() {
        val text =
            ics(
                """
                BEGIN:VEVENT
                UID:1
                SUMMARY:Standup
                LOCATION:Room 2
                DTSTART;TZID=America/New_York:20261218T090000
                DTEND;TZID=America/New_York:20261218T091500
                END:VEVENT
                """,
                """
                BEGIN:VEVENT
                UID:2
                SUMMARY:Call
                DTSTART:20261218T200000Z
                DURATION:PT1H
                END:VEVENT
                """,
                """
                BEGIN:VEVENT
                UID:3
                SUMMARY:Floating lunch
                DTSTART:20261218T120000
                DTEND:20261218T130000
                END:VEVENT
                """,
            )

        val events = IcsParser.events(text, from, until, zone)

        assertEquals(listOf("Standup", "Floating lunch", "Call"), events.map { it.title })
        assertEquals(Instant.parse("2026-12-18T14:00:00Z"), events[0].start)
        assertEquals(Instant.parse("2026-12-18T14:15:00Z"), events[0].end)
        assertEquals("Room 2", events[0].location)
        assertEquals(Instant.parse("2026-12-18T17:00:00Z"), events[1].start)
        assertEquals(Instant.parse("2026-12-18T21:00:00Z"), events[2].end)
    }

    @Test
    fun `all-day events start at local midnight and last a day by default`() {
        val text =
            ics(
                """
                BEGIN:VEVENT
                UID:h
                SUMMARY:Holiday
                DTSTART;VALUE=DATE:20261219
                END:VEVENT
                """,
            )
        val event = IcsParser.events(text, from, until, zone).single()
        assertTrue(event.allDay)
        assertEquals(LocalDate.of(2026, 12, 19).atStartOfDay(zone).toInstant(), event.start)
        assertEquals(LocalDate.of(2026, 12, 20).atStartOfDay(zone).toInstant(), event.end)
    }

    @Test
    fun `expands recurrences, skips exceptions and applies moved occurrences`() {
        val text =
            ics(
                """
                BEGIN:VEVENT
                UID:daily
                SUMMARY:Walk
                DTSTART;TZID=America/New_York:20261201T080000
                DTEND;TZID=America/New_York:20261201T083000
                RRULE:FREQ=DAILY
                EXDATE;TZID=America/New_York:20261219T080000
                END:VEVENT
                """,
                """
                BEGIN:VEVENT
                UID:daily
                RECURRENCE-ID;TZID=America/New_York:20261220T080000
                SUMMARY:Walk (late)
                DTSTART;TZID=America/New_York:20261220T100000
                DTEND;TZID=America/New_York:20261220T103000
                END:VEVENT
                """,
            )

        val events = IcsParser.events(text, from, until, zone)

        // 18th 08:00 is still running at 07:00? No: it starts after 07:00 local, so it is upcoming.
        assertEquals(
            listOf(
                "Walk" to Instant.parse("2026-12-18T13:00:00Z"),
                "Walk (late)" to Instant.parse("2026-12-20T15:00:00Z"),
            ),
            events.map { it.title to it.start },
        )
    }

    @Test
    fun `keeps an occurrence that is already under way and drops cancelled events`() {
        val text =
            ics(
                """
                BEGIN:VEVENT
                UID:w
                SUMMARY:Workshop
                DTSTART:20261218T110000Z
                DTEND:20261218T130000Z
                RRULE:FREQ=WEEKLY;COUNT=3
                END:VEVENT
                """,
                """
                BEGIN:VEVENT
                UID:c
                SUMMARY:Cancelled
                STATUS:CANCELLED
                DTSTART:20261218T150000Z
                DTEND:20261218T160000Z
                END:VEVENT
                """,
            )
        val events = IcsParser.events(text, from, until, zone)
        assertEquals(listOf("Workshop"), events.map { it.title })
        assertEquals(Instant.parse("2026-12-18T11:00:00Z"), events.single().start)
    }

    @Test
    fun `rejects text that is not a calendar`() {
        assertFailsWith<InvalidCalendarException> { IcsParser.events("<html>login</html>", from, until, zone) }
    }
}
