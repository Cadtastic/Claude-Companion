package dev.companion.domain.port

import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.model.CalendarResult
import dev.companion.domain.model.PowerStatus
import kotlinx.coroutines.flow.Flow
import java.time.Instant

/** Charger and battery state (F6). Emits the current state on collection, then every change. */
public interface PowerMonitor {
    public val status: Flow<PowerStatus>
}

/** Upcoming events from the configured calendar (F6). */
public fun interface CalendarSource {
    /**
     * Events that overlap [from] until [until], soonest first, with recurring
     * events expanded into occurrences. Never throws for expected failures.
     */
    public suspend fun upcoming(from: Instant, until: Instant): CalendarResult
}

/** Device-local, encrypted storage for the calendar account. Values never leave the device except to the calendar server. */
public interface CalendarAccountStore {
    public suspend fun get(): CalendarAccount?

    public suspend fun set(account: CalendarAccount)

    public suspend fun clear()
}
