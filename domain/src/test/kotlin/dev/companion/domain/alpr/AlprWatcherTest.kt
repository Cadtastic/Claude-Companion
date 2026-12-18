package dev.companion.domain.alpr

import dev.companion.domain.fake.FakeAlprMap
import dev.companion.domain.fake.FakeConnectivityMonitor
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeTextToSpeech
import dev.companion.domain.fake.InMemoryAlprCache
import dev.companion.domain.fake.RecordingAlprAlerts
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.AlprArea
import dev.companion.domain.model.AlprMapError
import dev.companion.domain.model.AlprMapResult
import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.PowerTier
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class AlprWatcherTest {
    private val location = FakeLocationSource()
    private val map = FakeAlprMap()
    private val cache = InMemoryAlprCache()
    private val alerts = RecordingAlprAlerts()
    private val speech = FakeTextToSpeech()
    private val network = FakeConnectivityMonitor()
    private val tier = MutableStateFlow(PowerTier.NORMAL)
    private val errors = mutableListOf<Exception>()
    private var now = 1_000_000L
    private val settings = FakeSettingsRepository(testSettings(alpr = AlprSettings(areaGridMeters = 0)))

    private fun watcher() =
        AlprWatcher(location, map, cache, alerts, speech, network, settings, tier, { now }) { errors += it }

    private fun TestScope.start() = launch { watcher().run() }.also { runCurrent() }

    private fun freshArea(vararg cameras: dev.companion.domain.model.AlprCamera) =
        AlprArea(ORIGIN, 25_000, now, cameras.toList())

    @Test
    fun `uses the cached area offline and warns aloud and on screen`() = runTest {
        cache.area = freshArea(camera(300.0, facing = listOf(180.0), manufacturer = "Flock Safety"))
        network.connectivity.value = Connectivity.OFFLINE
        val job = start()

        location.push(fix(0.0))
        runCurrent()

        assertEquals(listOf("Flock Safety plate reader ahead, 1000 feet, facing you."), speech.spoken)
        assertEquals(1, alerts.shown.size)
        assertTrue(map.queries.isEmpty())
        job.cancel()
    }

    @Test
    fun `downloads a missing area once, saves it, then uses it`() = runTest {
        map.result = AlprMapResult.Ok(listOf(camera(200.0)))
        val job = start()

        location.push(fix(0.0))
        runCurrent()
        assertEquals(1, map.queries.size)
        assertEquals(25_000, map.queries.single().radiusMeters)
        assertEquals(1, cache.saves)

        location.push(fix(10.0))
        runCurrent()
        assertEquals(1, map.queries.size)
        assertEquals(1, alerts.shown.size)
        job.cancel()
    }

    @Test
    fun `a failed download waits before trying again`() = runTest {
        map.result = AlprMapResult.Failed(AlprMapError.BUSY)
        val job = start()

        location.push(fix(0.0))
        runCurrent()
        location.push(fix(10.0))
        runCurrent()
        assertEquals(1, map.queries.size)

        now += AlprSettings.DEFAULT_RETRY_AFTER_MS
        location.push(fix(20.0))
        runCurrent()
        assertEquals(2, map.queries.size)
        job.cancel()
    }

    @Test
    fun `a stale area is not refreshed on metered data`() = runTest {
        cache.area = freshArea().copy(fetchedAtMillis = now - AlprSettings.DEFAULT_REFRESH_AFTER_MS - 1)
        network.connectivity.value = Connectivity.CELLULAR
        val job = start()

        location.push(fix(0.0))
        runCurrent()
        assertTrue(map.queries.isEmpty())

        network.connectivity.value = Connectivity.WIFI
        location.push(fix(5.0))
        runCurrent()
        assertEquals(1, map.queries.size)
        job.cancel()
    }

    @Test
    fun `a missing area is downloaded even on metered data`() = runTest {
        network.connectivity.value = Connectivity.CELLULAR
        val job = start()
        location.push(fix(0.0))
        runCurrent()
        assertEquals(1, map.queries.size)
        job.cancel()
    }

    @Test
    fun `fix requests follow the nearest camera and the power tier`() = runTest {
        cache.area = freshArea(camera(3_400.0, id = "node/far"))
        network.connectivity.value = Connectivity.OFFLINE
        val job = start()
        assertEquals(FixQuality.BALANCED, location.requests.last().quality)

        location.push(fix(0.0))
        runCurrent()
        assertEquals(30_000, location.requests.last().intervalMs)

        tier.value = PowerTier.SAVER
        runCurrent()
        assertEquals(60_000, location.requests.last().intervalMs)
        job.cancel()
    }

    @Test
    fun `rough fixes still download the area and tighten the next request`() = runTest {
        map.result = AlprMapResult.Ok(listOf(camera(900.0)))
        val job = start()

        // 500 m accuracy: useless for warnings, enough for a 5 km grid cell.
        location.push(fix(0.0, accuracy = 500f))
        runCurrent()
        assertEquals(1, map.queries.size)
        // The new area is applied at once: the camera may be as close as 400 m, so fast satellite fixes.
        assertEquals(FixQuality.HIGH, location.requests.last().quality)
        assertEquals(settings.settings.value.alpr.minIntervalMs, location.requests.last().intervalMs)
        assertTrue(alerts.shown.isEmpty())
        job.cancel()
    }

    @Test
    fun `the download back-off survives the guard restarting the feature`() = runTest {
        map.result = AlprMapResult.Failed(AlprMapError.BUSY)
        val watcher = watcher()
        val first = launch { watcher.run() }
        runCurrent()
        location.push(fix(0.0))
        runCurrent()
        first.cancel()
        val second = launch { watcher.run() }
        runCurrent()
        location.push(fix(5.0))
        runCurrent()
        assertEquals(1, map.queries.size)
        second.cancel()
    }

    @Test
    fun `speaking and notifying follow the settings`() = runTest {
        settings.settings.value = testSettings(alpr = AlprSettings(areaGridMeters = 0, speak = false))
        cache.area = freshArea(camera(100.0))
        network.connectivity.value = Connectivity.OFFLINE
        val job = start()
        location.push(fix(0.0))
        runCurrent()
        assertTrue(speech.spoken.isEmpty())
        assertEquals(1, alerts.shown.size)
        job.cancel()
    }

    @Test
    fun `switching the feature off in config stops watching`() = runTest {
        val job = start()
        assertEquals(1, location.requests.size)
        settings.settings.value = testSettings(alpr = AlprSettings(enabled = false))
        runCurrent()
        location.push(fix(0.0))
        runCurrent()
        assertTrue(map.queries.isEmpty())
        job.cancel()
    }

    @Test
    fun `a broken cache save is reported and the area is still used`() = runTest {
        cache.failSaves = true
        map.result = AlprMapResult.Ok(listOf(camera(150.0)))
        val job = start()
        location.push(fix(0.0))
        runCurrent()
        location.push(fix(1.0))
        runCurrent()
        assertEquals(1, errors.size)
        assertEquals(1, alerts.shown.size)
        job.cancel()
    }

    @Test
    fun `only the nearest cameras are kept`() {
        val cameras =
            listOf(camera(5_000.0, id = "node/a"), camera(100.0, id = "node/b"), camera(2_000.0, id = "node/c"))
        assertEquals(listOf("node/b", "node/c"), AlprWatcher.nearestFirst(cameras, ORIGIN, 2).map { it.id })
    }
}
