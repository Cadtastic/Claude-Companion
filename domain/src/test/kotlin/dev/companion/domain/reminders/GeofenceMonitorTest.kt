package dev.companion.domain.reminders

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeMotionTrigger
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
import dev.companion.domain.model.PowerTier
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.model.ReminderTrigger
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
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

    private val motion = FakeMotionTrigger()
    private val tier = MutableStateFlow(PowerTier.NORMAL)
    private val saving =
        GeofenceMonitor(store, location, power, alerts, settings, tts, powerTier = tier, motion = motion)

    /** A fix [meters] north of the office at [timeMs], far enough out that nothing fires. */
    private fun away(meters: Double, timeMs: Long) = northOf(center, meters).copy(timeMillis = timeMs)

    @Test
    fun `pauses fixes while still and resumes on motion`() = runTest {
        val end = async { saving.run() }
        runCurrent()
        location.push(away(2_000.0, 0))
        runCurrent()
        location.push(away(2_030.0, 300_000))
        runCurrent()
        val requestsWhileStill = location.requests.size
        assertEquals(1, motion.armed.value)

        motion.move()
        runCurrent()
        assertEquals(0, motion.armed.value)
        assertEquals(requestsWhileStill + 1, location.requests.size)
        location.push(northOf(center, 20.0))
        runCurrent()
        assertEquals(listOf(arrive to office), alerts.alerted)
        assertEquals(WatchEnd.NOTHING_TO_WATCH, end.await())
    }

    @Test
    fun `never pauses without a motion sensor or with still pausing off`() = runTest {
        val noSensor =
            GeofenceMonitor(
                store,
                location,
                power,
                alerts,
                settings,
                tts,
                motion = FakeMotionTrigger(available = false),
            )
        stayPutFor(noSensor)
        settings.settings.value = settings.settings.value.copy(reminders = ReminderSettings(pauseWhenStill = false))
        stayPutFor(saving)
    }

    private suspend fun kotlinx.coroutines.test.TestScope.stayPutFor(monitor: GeofenceMonitor) {
        val end = async { monitor.run() }
        runCurrent()
        location.push(away(2_000.0, 0))
        runCurrent()
        val requests = location.requests.size
        location.push(away(2_000.0, 600_000))
        runCurrent()
        assertEquals(0, motion.armed.value)
        assertEquals(requests, location.requests.size)
        assertTrue(end.isActive)
        end.cancel()
    }

    @Test
    fun `critical battery stops fixes until the tier recovers`() = runTest {
        val end = async { saving.run() }
        runCurrent()
        val before = location.requests.size
        tier.value = PowerTier.CRITICAL
        runCurrent()
        location.push(northOf(center, 0.0))
        runCurrent()
        assertTrue(alerts.alerted.isEmpty())
        assertEquals(before, location.requests.size)

        tier.value = PowerTier.SAVER
        runCurrent()
        assertEquals(before + 1, location.requests.size)
        end.cancel()
    }

    @Test
    fun `saver tier never asks for satellite fixes`() = runTest {
        tier.value = PowerTier.SAVER
        val end = async { saving.run() }
        runCurrent()
        location.push(northOf(center, 500.0))
        runCurrent()
        assertEquals(FixQuality.BALANCED, location.requests.last().quality)
        end.cancel()
    }

    /** Starts [saving], then lets fixes stay put until it pauses for stillness. */
    private suspend fun kotlinx.coroutines.test.TestScope.startStill(): kotlinx.coroutines.Deferred<WatchEnd> {
        val end = async { saving.run() }
        runCurrent()
        location.push(away(2_000.0, 0))
        runCurrent()
        location.push(away(2_000.0, 300_000))
        runCurrent()
        assertEquals(1, motion.armed.value)
        return end
    }

    @Test
    fun `a place added during a still pause gets a fix before the pause resumes`() = runTest {
        val end = startStill()
        val requests = location.requests.size
        val gym = Place("g", "Gym", northOf(center, 2_000.0).point, 150)
        store.update {
            it.savePlace(gym).addReminder(LocationReminder("l", "g", "stretch", ReminderTrigger.LEAVE, 0L))
        }
        runCurrent()
        assertEquals(0, motion.armed.value)
        assertEquals(requests + 1, location.requests.size)
        location.push(away(2_000.0, 400_000))
        runCurrent()
        assertEquals(Presence.INSIDE, store.book.value.presenceOf("g"))
        assertEquals(1, motion.armed.value)
        end.cancel()
    }

    @Test
    fun `a critical pause forgets stillness so fixes resume with the battery`() = runTest {
        val end = startStill()
        tier.value = PowerTier.CRITICAL
        runCurrent()
        assertEquals(0, motion.armed.value)
        val requests = location.requests.size
        tier.value = PowerTier.NORMAL
        runCurrent()
        assertEquals(requests + 1, location.requests.size)
        assertEquals(0, motion.armed.value)
        end.cancel()
    }
}
