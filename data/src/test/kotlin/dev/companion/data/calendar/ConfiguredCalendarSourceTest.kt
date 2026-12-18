package dev.companion.data.calendar

import dev.companion.domain.fake.FakeCalendarAccountStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.model.CalendarError
import dev.companion.domain.model.CalendarResult
import dev.companion.domain.model.CalendarSettings
import dev.companion.domain.model.CalendarSourceType
import dev.companion.domain.model.DockSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class ConfiguredCalendarSourceTest {
    private val from = Instant.parse("2026-12-18T00:00:00Z")
    private val until = from.plusSeconds(3600)
    private val accounts = FakeCalendarAccountStore()
    private val used = mutableListOf<CalendarSourceType>()

    private fun source(type: CalendarSourceType) = ConfiguredCalendarSource(
        settings = FakeSettingsRepository(
            testSettings(dock = DockSettings(calendar = CalendarSettings(source = type))),
        ),
        accounts = accounts,
        readers =
        CalendarSourceType.entries.associateWith { kind ->
            CalendarReader { _, _, _, _ ->
                used += kind
                CalendarResult.Events(emptyList())
            }
        },
        zone = { ZoneOffset.UTC },
        io = Dispatchers.Unconfined,
    )

    @Test
    fun `none reads nothing`() = runTest {
        accounts.account = CalendarAccount("https://cal.example/a.ics")
        assertEquals(CalendarResult.Events(emptyList()), source(CalendarSourceType.NONE).upcoming(from, until))
        assertEquals(emptyList(), used)
    }

    @Test
    fun `reports a missing account`() = runTest {
        assertEquals(
            CalendarResult.Failed(CalendarError.NOT_CONFIGURED),
            source(CalendarSourceType.ICS).upcoming(from, until),
        )
    }

    @Test
    fun `uses the reader for the configured type`() = runTest {
        accounts.account = CalendarAccount("https://cal.example/dav/", "me", "pw")
        source(CalendarSourceType.CALDAV).upcoming(from, until)
        assertEquals(listOf(CalendarSourceType.CALDAV), used)
    }
}
