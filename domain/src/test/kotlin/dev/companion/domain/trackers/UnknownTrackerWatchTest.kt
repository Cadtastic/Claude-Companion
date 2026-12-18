package dev.companion.domain.trackers

import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeTrackerScanner
import dev.companion.domain.fake.FakeTrackerSoundPlayer
import dev.companion.domain.fake.InMemoryTrackerIgnoreStore
import dev.companion.domain.fake.METERS_PER_DEGREE_LAT
import dev.companion.domain.fake.RecordingTrackerAlerts
import dev.companion.domain.model.BleAdvert
import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.PowerTier
import dev.companion.domain.model.ScanPower
import dev.companion.domain.model.ScannerStatus
import dev.companion.domain.model.SoundResult
import dev.companion.domain.model.TrackerKind
import dev.companion.domain.model.TrackerSettings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class UnknownTrackerWatchTest {
    private val scanner = FakeTrackerScanner()
    private val location = FakeLocationSource()
    private val alerts = RecordingTrackerAlerts()
    private val ignores = InMemoryTrackerIgnoreStore()
    private val sound = FakeTrackerSoundPlayer()
    private val tier = MutableStateFlow(PowerTier.NORMAL)
    private val settings = MutableStateFlow(TrackerSettings())
    private val start = GeoPoint(51.5, -0.12)

    private fun TestScope.watch(): UnknownTrackerWatch {
        val watch =
            UnknownTrackerWatch(scanner, location, alerts, ignores, sound, tier, settings, clock = {
                testScheduler.currentTime
            })
        backgroundScope.launch { watch.run() }
        runCurrent()
        return watch
    }

    private fun TestScope.airTag(address: String = "AA:00", separated: Boolean = true) {
        val payload = if (separated) {
            byteArrayOf(
                0x12,
                0x19,
                0x10,
            ) + ByteArray(25)
        } else {
            byteArrayOf(0x12, 0x02, 0x00, 0x00)
        }
        scanner.emit(BleAdvert(address, -65, testScheduler.currentTime, manufacturerData = mapOf(0x004C to payload)))
        runCurrent()
    }

    private fun TestScope.dultTag(address: String = "DD:00") {
        scanner.emit(
            BleAdvert(address, -65, testScheduler.currentTime, serviceData = mapOf(0xFCB2 to byteArrayOf(0x02, 0x00))),
        )
        runCurrent()
    }

    private fun TestScope.fixNorth(meters: Double) {
        location.push(
            LocationFix(
                GeoPoint(start.latitude + meters / METERS_PER_DEGREE_LAT, start.longitude),
                10f,
                testScheduler.currentTime,
            ),
        )
        runCurrent()
    }

    /** Three stops 15 minutes and 400 m apart, with the tag heard at each. */
    private fun TestScope.walkWith(tag: TestScope.() -> Unit) {
        repeat(3) { stop ->
            if (stop > 0) advanceTimeBy(15 * MINUTE)
            runCurrent()
            tag()
            fixNorth(stop * 400.0)
        }
    }

    @Test
    fun `a separated tag that walks with you raises one alert`() = runTest {
        val watch = watch()
        assertEquals(listOf(ScanPower.LOW_POWER to TrackerSettings.DEFAULT_REPORT_DELAY_MS), scanner.scans)
        assertEquals(ScannerStatus.READY, watch.scannerStatus.value)

        walkWith { airTag() }

        assertEquals(1, alerts.alerts.size)
        assertEquals(TrackerKind.FIND_MY, alerts.alerts.single().kind)
        assertEquals(listOf(alerts.alerts.single().id), watch.suspects.value.map { it.id })
        assertTrue(location.requests.all { it.quality == FixQuality.BALANCED })
    }

    @Test
    fun `no location is asked for until a tag is heard, and it stops once tags are gone`() = runTest {
        watch()
        advanceTimeBy(10 * MINUTE)
        assertTrue(location.requests.isEmpty())
        airTag()
        assertEquals(1, location.requests.size)
        // Pruning notices the tag is gone and drops the location request; a new sighting asks again.
        advanceTimeBy(7 * MINUTE)
        airTag()
        assertEquals(2, location.requests.size)
    }

    @Test
    fun `fixes are asked for again after location goes away while a tag is around`() = runTest {
        watch()
        airTag()
        assertEquals(1, location.requests.size)
        location.endUpdates()
        runCurrent()
        airTag()
        advanceTimeBy(60_001)
        assertEquals(2, location.requests.size)
    }

    @Test
    fun `near-owner tags and switched-off kinds are ignored`() = runTest {
        settings.value = TrackerSettings(kinds = setOf(TrackerKind.TILE))
        watch()
        airTag()
        assertTrue(location.requests.isEmpty())
        settings.value = TrackerSettings()
        runCurrent()
        airTag(separated = false)
        assertTrue(location.requests.isEmpty())
    }

    @Test
    fun `the saver tier scans in short windows with pauses and low-power fixes`() = runTest {
        tier.value = PowerTier.SAVER
        watch()
        // Short windows deliver at once: batching would hold back their end.
        assertEquals(listOf(ScanPower.LOW_POWER to 0L), scanner.scans)
        advanceTimeBy(TrackerSettings.DEFAULT_SAVER_SCAN_WINDOW_MS + 1)
        advanceTimeBy(TrackerSettings.DEFAULT_SAVER_SCAN_PAUSE_MS - 2)
        assertEquals(1, scanner.scans.size)
        advanceTimeBy(2)
        assertEquals(2, scanner.scans.size)
        airTag()
        assertEquals(FixQuality.LOW_POWER, location.requests.single().quality)
        assertEquals(TrackerSettings.DEFAULT_FIX_INTERVAL_MS * 2, location.requests.single().intervalMs)
    }

    @Test
    fun `the normal scan restarts at the end of its window`() = runTest {
        watch()
        advanceTimeBy(TrackerSettings.DEFAULT_SCAN_WINDOW_MS + 1)
        assertEquals(2, scanner.scans.size)
    }

    @Test
    fun `without Bluetooth it waits and tries again`() = runTest {
        scanner.status = ScannerStatus.NO_PERMISSION
        val watch = watch()
        assertTrue(scanner.scans.isEmpty())
        assertEquals(ScannerStatus.NO_PERMISSION, watch.scannerStatus.value)
        scanner.status = ScannerStatus.READY
        advanceTimeBy(60_001)
        assertEquals(1, scanner.scans.size)
        // A scan that ends by itself (Bluetooth switched off) is retried after a minute, not at once.
        scanner.end()
        runCurrent()
        assertEquals(1, scanner.scans.size)
        advanceTimeBy(60_001)
        assertEquals(2, scanner.scans.size)
    }

    @Test
    fun `ignoring a suspect remembers it and clears the list`() = runTest {
        val watch = watch()
        walkWith { airTag("AA:01") }
        val suspect = watch.suspects.value.single()
        watch.ignore(suspect)
        runCurrent()
        assertEquals(setOf("FIND_MY:AA:01"), ignores.ignored.value)
        assertTrue(watch.suspects.value.isEmpty())
        watch.clearIgnored()
        runCurrent()
        assertEquals(1, ignores.clears)
        assertEquals(1, watch.suspects.value.size)
    }

    @Test
    fun `only DULT tags are asked to play a sound`() = runTest {
        val watch = watch()
        walkWith {
            airTag("AA:02")
            dultTag("DD:02")
        }
        val byKind = watch.suspects.value.associateBy { it.kind }
        assertEquals(SoundResult.NOT_SUPPORTED, watch.playSound(byKind.getValue(TrackerKind.FIND_MY)))
        assertEquals(SoundResult.STARTED, watch.playSound(byKind.getValue(TrackerKind.FIND_HUB)))
        assertEquals(listOf("DD:02"), sound.played)
    }

    @Test
    fun `the scanner status clears when the watch stops`() = runTest {
        val watch =
            UnknownTrackerWatch(scanner, location, alerts, ignores, sound, tier, settings, clock = {
                testScheduler.currentTime
            })
        val job = backgroundScope.launch { watch.run() }
        runCurrent()
        assertEquals(ScannerStatus.READY, watch.scannerStatus.value)
        job.cancel()
        runCurrent()
        assertNull(watch.scannerStatus.value)
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
