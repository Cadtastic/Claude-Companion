package dev.companion.data.calendar

import biweekly.Biweekly
import biweekly.ICalendar
import biweekly.component.VEvent
import biweekly.io.TimezoneInfo
import biweekly.property.DateOrDateTimeProperty
import biweekly.util.ICalDate
import dev.companion.domain.model.CalendarEvent
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Date
import java.util.TimeZone

/** The text is not iCalendar data. */
public class InvalidCalendarException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Turns iCalendar text into the events that overlap a time window, with
 * recurring events expanded into occurrences (RRULE, RDATE, EXDATE) and moved
 * or cancelled occurrences (RECURRENCE-ID) applied. Parsing and recurrence
 * maths come from biweekly; this class only maps the result to domain events.
 *
 * Floating times and all-day dates are read in [zone], the device's time zone.
 */
public object IcsParser {
    /** Guards against rules that would otherwise yield occurrences for ever. */
    private const val MAX_OCCURRENCES_PER_EVENT = 2_000

    @Throws(InvalidCalendarException::class)
    public fun events(text: String, from: Instant, until: Instant, zone: ZoneId): List<CalendarEvent> {
        require(until.isAfter(from)) { "until must be after from" }
        val calendars =
            try {
                Biweekly.parse(text).all()
            } catch (
                @Suppress("TooGenericExceptionCaught") e: RuntimeException,
            ) {
                throw InvalidCalendarException("Unreadable iCalendar data", e)
            }
        if (calendars.isEmpty()) throw InvalidCalendarException("No VCALENDAR found")
        return calendars
            .flatMap { CalendarExpander(it, zone).events(from, until) }
            .sortedWith(compareBy<CalendarEvent> { it.start }.thenBy { it.title })
    }

    private class CalendarExpander(private val ical: ICalendar, private val zone: ZoneId) {
        private val timezones: TimezoneInfo = ical.timezoneInfo

        fun events(from: Instant, until: Instant): List<CalendarEvent> {
            val all = ical.events.filter { it.dateStart?.value != null }
            // Occurrences replaced by a RECURRENCE-ID override, per UID.
            val overridden =
                all
                    .filter { it.recurrenceId?.value != null }
                    .groupBy({ it.uid?.value }, { instantOf(it.recurrenceId) })
            return all.flatMap { event ->
                if (event.status?.isCancelled == true) return@flatMap emptyList()
                if (event.recurrenceId?.value != null ||
                    event.recurrenceRule == null &&
                    event.recurrenceDates.isEmpty()
                ) {
                    listOfNotNull(single(event).takeIf { it.overlaps(from, until) })
                } else {
                    occurrences(event, overridden[event.uid?.value].orEmpty().toSet(), from, until)
                }
            }
        }

        private fun single(event: VEvent): CalendarEvent {
            val start = instantOf(event.dateStart)
            return toEvent(event, start, start.plus(length(event, start)))
        }

        private fun occurrences(event: VEvent, skip: Set<Instant>, from: Instant, until: Instant): List<CalendarEvent> {
            val first = instantOf(event.dateStart)
            val length = length(event, first)
            val iterator = event.getDateIterator(recurrenceZone(event))
            // Start a little early so occurrences already under way are kept.
            iterator.advanceTo(Date.from(from.minus(length)))
            val found = mutableListOf<CalendarEvent>()
            var count = 0
            while (iterator.hasNext() && count++ < MAX_OCCURRENCES_PER_EVENT) {
                val start = occurrenceInstant(event, iterator.next())
                if (!start.isBefore(until)) break
                if (start in skip) continue
                val occurrence = toEvent(event, start, start.plus(length))
                if (occurrence.overlaps(from, until)) found += occurrence
            }
            return found
        }

        private fun toEvent(event: VEvent, start: Instant, end: Instant) = CalendarEvent(
            title = event.summary?.value?.trim().orEmpty(),
            start = start,
            end = if (end.isBefore(start)) start else end,
            allDay = isAllDay(event),
            location = event.location?.value?.trim()?.takeIf { it.isNotEmpty() },
        )

        private fun length(event: VEvent, start: Instant): Duration {
            event.duration?.value?.let { return Duration.ofMillis(it.toMillis()) }
            event.dateEnd?.value?.let { return Duration.between(start, instantOf(event.dateEnd)) }
            // RFC 5545 3.6.1: no end means one day for a date, zero length for a date-time.
            return if (isAllDay(event)) Duration.ofDays(1) else Duration.ZERO
        }

        private fun isAllDay(event: VEvent): Boolean = event.dateStart?.value?.hasTime() == false

        /** The absolute time of a date property, reading dates and floating times in the device zone. */
        private fun instantOf(property: DateOrDateTimeProperty): Instant {
            val value: ICalDate = property.value
            val raw = value.rawComponents
            return when {
                !value.hasTime() -> LocalDate.of(raw.year, raw.month, raw.date).atStartOfDay(zone).toInstant()
                timezones.isFloating(property) && raw != null ->
                    LocalDateTime.of(raw.year, raw.month, raw.date, raw.hour, raw.minute, raw.second)
                        .atZone(zone)
                        .toInstant()
                else -> value.toInstant()
            }
        }

        /** Recurrence is computed in the start's own time zone, so "every day at 9" survives DST changes. */
        private fun recurrenceZone(event: VEvent): TimeZone = when {
            isAllDay(event) || timezones.isFloating(event.dateStart) -> TimeZone.getTimeZone(zone)
            else -> timezones.getTimezone(event.dateStart)?.timeZone ?: TimeZone.getTimeZone("UTC")
        }

        private fun occurrenceInstant(event: VEvent, date: Date): Instant {
            if (!isAllDay(event)) return date.toInstant()
            // All-day occurrences come back as midnight in the recurrence zone; keep the calendar date.
            return date.toInstant().atZone(zone).toLocalDate().atStartOfDay(zone).toInstant()
        }
    }

    private fun CalendarEvent.overlaps(from: Instant, until: Instant): Boolean =
        start.isBefore(until) && (end.isAfter(from) || (end == start && !start.isBefore(from)))
}
