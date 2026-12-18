package dev.companion.data.calendar

import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.CalendarResult
import dev.companion.domain.model.CalendarSourceType
import dev.companion.domain.port.CalendarAccountStore
import dev.companion.domain.port.CalendarSource
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

/**
 * The [CalendarSource] the dock uses: picks the reader for the configured
 * source type (docs/configuration.md#dock) and the account stored on the
 * device. Without an account it reports [CalendarError.NOT_CONFIGURED].
 */
public class ConfiguredCalendarSource(
    private val settings: SettingsRepository,
    private val accounts: CalendarAccountStore,
    private val readers: Map<CalendarSourceType, CalendarReader>,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : CalendarSource {
    override suspend fun upcoming(from: Instant, until: Instant): CalendarResult {
        val type = settings.settings.first().dock.calendar.source
        if (type == CalendarSourceType.NONE) return CalendarResult.Events(emptyList())
        val reader = readers[type] ?: return CalendarResult.Failed(CalendarError.NOT_CONFIGURED)
        val account = accounts.get() ?: return CalendarResult.Failed(CalendarError.NOT_CONFIGURED)
        return withContext(io) { reader.read(account, from, until, zone()) }
    }

    public companion object {
        /** The built-in readers, sharing one HTTP client. */
        public fun defaultReaders(http: CalendarHttp = CalendarHttp()): Map<CalendarSourceType, CalendarReader> = mapOf(
            CalendarSourceType.ICS to IcsCalendarReader(http),
            CalendarSourceType.CALDAV to CalDavCalendarReader(http),
        )
    }
}
