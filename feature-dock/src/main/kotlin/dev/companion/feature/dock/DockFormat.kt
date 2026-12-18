package dev.companion.feature.dock

import dev.companion.domain.model.CalendarEvent
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Plain text for the dock's time labels; pure so it is unit tested on the JVM. */
internal object DockFormat {
    private const val SOON_MINUTES = 60L

    fun clock(now: Instant, zone: ZoneId, use24Hour: Boolean, locale: Locale): String =
        DateTimeFormatter.ofPattern(if (use24Hour) "HH:mm" else "h:mm", locale).format(now.atZone(zone))

    /** AM/PM marker for 12-hour clocks, or `null` with a 24-hour clock. */
    fun meridiem(now: Instant, zone: ZoneId, use24Hour: Boolean, locale: Locale): String? =
        if (use24Hour) null else DateTimeFormatter.ofPattern("a", locale).format(now.atZone(zone))

    fun date(now: Instant, zone: ZoneId, locale: Locale): String =
        DateTimeFormatter.ofPattern("EEEE d MMMM", locale).format(now.atZone(zone))

    /**
     * When an event happens, relative to [now]: "Now, until 9:15", "In 25 min",
     * "14:00", "Tomorrow 9:00", "All day" or "Tomorrow, all day".
     */
    fun eventTime(event: CalendarEvent, now: Instant, zone: ZoneId, use24Hour: Boolean, locale: Locale): String {
        val time = DateTimeFormatter.ofPattern(if (use24Hour) "HH:mm" else "h:mm a", locale)
        val day = dayLabel(event.start, now, zone, locale)
        if (event.allDay) return if (day == null) "All day" else "$day, all day"
        val started = !event.start.isAfter(now)
        if (started) return "Now, until ${time.format(event.end.atZone(zone))}"
        val minutes = Duration.between(now, event.start).toMinutes()
        if (minutes < SOON_MINUTES && day == null) return if (minutes < 1) "Starting now" else "In $minutes min"
        val clock = time.format(event.start.atZone(zone))
        return if (day == null) clock else "$day $clock"
    }

    /** `null` for today, "Tomorrow", or a weekday name. */
    private fun dayLabel(start: Instant, now: Instant, zone: ZoneId, locale: Locale): String? {
        val days = ChronoUnit.DAYS.between(now.atZone(zone).toLocalDate(), start.atZone(zone).toLocalDate())
        return when {
            days <= 0L -> null
            days == 1L -> "Tomorrow"
            else -> start.atZone(zone).dayOfWeek.getDisplayName(TextStyle.FULL, locale)
        }
    }
}
