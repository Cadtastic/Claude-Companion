package dev.companion.data.calendar

import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.CalendarResult
import java.time.Instant
import java.time.ZoneId

/** Reads one calendar account for a time window. Blocking; adapters call it on an IO dispatcher. */
public fun interface CalendarReader {
    public fun read(account: CalendarAccount, from: Instant, until: Instant, zone: ZoneId): CalendarResult
}

/** An iCalendar subscription (`.ics` or `webcal://` URL): downloads the whole file and expands it locally. */
public class IcsCalendarReader(private val http: CalendarHttp) : CalendarReader {
    override fun read(account: CalendarAccount, from: Instant, until: Instant, zone: ZoneId): CalendarResult =
        when (val outcome = http.send(account, "GET", headers = mapOf("Accept" to "text/calendar"))) {
            is HttpOutcome.Failed -> CalendarResult.Failed(outcome.error)
            is HttpOutcome.Body ->
                try {
                    CalendarResult.Events(IcsParser.events(outcome.text, from, until, zone))
                } catch (_: InvalidCalendarException) {
                    CalendarResult.Failed(CalendarError.INVALID_DATA)
                }
        }
}
