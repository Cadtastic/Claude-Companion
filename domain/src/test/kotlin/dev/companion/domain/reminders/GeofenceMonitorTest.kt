package dev.companion.domain.reminders

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakePowerMonitor
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeTextToSpeech
import dev.companion.domain.fake.InMemoryLocationReminderStore
import dev.companion.domain.fake.RecordingReminderAlerts
import dev.companion.domain.fake.northOf
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.model.ReminderTrigger
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class GeofenceMonitorTest {
    private val center = GeoPoint(47.0, 8.0)
    private val office = Place("p", "Office", center, 150)
    private val arrive = LocationReminder("a", "p", "call Sam", ReminderTrigger.ARRIVE, 0L)
    private val store =
        InMemoryLocationReminderStore(
            ReminderBook(listOf(office), listOf(arrive)).withPresence(
                mapOf(
                    "p" to Presence.OUTSIDE,
                ),
            ),
        )
    private val location = FakeLocationSource()
    private val power = FakePowerMonitor(PowerStatus(charging = false, batteryPercent = 80))
    private val alerts = RecordingReminderAlerts()
    private val tts = FakeTextToSpeech()
    private val settings = FakeSettingsRepository(testSettings().copy(reminders = ReminderSettings()))
    private val monitor = GeofenceMonitor(store, location, power, alerts, settings, tts)

    @Test
    fun `fires, speaks and removes a reminder on arrival, then ends`() = runTest {
        val end = async { monitor.run() }
        runCurrent()
        location.push(northOf(center, 2_000.0))
        runCurrent()
        assertTrue(alerts.alerted.isEmpty())
        // Two kilometres out is not yet close enough for satellite fixes.
        assertEquals(FixQuality.BALANCED, location.requests.last().quality)
        location.push(northOf(center, 20.0))
        runCurrent()
        assertEquals(listOf(arrive to office), alerts.alerted)
        assertEquals(listOf("Reminder for Office: call Sam"), tts.spoken)
        assertTrue(store.book.value.reminders.isEmpty())
        assertEquals(WatchEnd.NOTHING_TO_WATCH, end.await())
    }

    @Test
    fun `approaching an edge switches to satellite fixes`() = runTest {
        val end = async { monitor.run() }
        runCurrent()
        location.push(northOf(center, 500.0))
        runCurrent()
        assertEquals(FixQuality.HIGH, location.requests.last().quality)
        end.cancel()
    }

    @Test
    fun `ends when location goes away`() = runTest {
        val end = async { monitor.run() }
        runCurrent()
        location.endUpdates()
        assertEquals(WatchEnd.LOCATION_UNAVAILABLE, end.await())
    }

    @Test
    fun `a failing alert still removes the reminder`() = runTest {
        alerts.fail = true
        val errors = mutableListOf<Exception>()
        val failing = GeofenceMonitor(store, location, power, alerts, settings, tts, onError = { errors += it })
        val end = async { failing.run() }
        runCurrent()
        location.push(northOf(center, 0.0))
        assertEquals(WatchEnd.NOTHING_TO_WATCH, end.await())
        assertEquals(1, errors.size)
    }

    @Test
    fun `needed follows reminders and the enabled switch`() = runTest {
        val values = mutableListOf<Boolean>()
        val job = async { monitor.needed.collect { values += it } }
        runCurrent()
        store.update { it.removeReminders(setOf("a")) }
        runCurrent()
        assertEquals(listOf(true, false), values)
        job.cancel()
    }
}
