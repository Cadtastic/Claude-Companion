package dev.companion.domain.guard

import dev.companion.domain.fake.FakeBluetoothPresence
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeWifiPresence
import dev.companion.domain.fake.InMemoryGuardStore
import dev.companion.domain.fake.northOf
import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardState
import dev.companion.domain.model.HomePresence
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class HomeDetectorTest {
    private val center = GeoPoint(45.0, -93.0)
    private val settings = GuardSettings(awayGraceMs = 60_000, homeCheckIntervalMs = 300_000)
    private val wifi = FakeWifiPresence()
    private val bluetooth = FakeBluetoothPresence()
    private val location = FakeLocationSource()

    private fun TestScope.watch(home: GuardHome): MutableList<HomePresence> {
        val store = InMemoryGuardStore(GuardState(GuardMode.AUTO, home))
        val detector = HomeDetector(store, wifi, bluetooth, location, MutableStateFlow(settings))
        val seen = mutableListOf<HomePresence>()
        backgroundScope.launch { detector.presence.collect { seen += it } }
        runCurrent()
        return seen
    }

    @Test
    fun `no home rule is unknown`() = runTest {
        assertEquals(listOf(HomePresence.UNKNOWN), watch(GuardHome()))
    }

    @Test
    fun `losing home wifi counts as away only after the grace period`() = runTest {
        wifi.connectedSsid.value = "HomeNet"
        val seen = watch(GuardHome(wifiSsids = setOf("HomeNet")))
        assertEquals(HomePresence.HOME, seen.last())
        wifi.connectedSsid.value = null
        advanceTimeBy(59_000)
        assertEquals(HomePresence.HOME, seen.last())
        // Back within the grace period: still home, never away.
        wifi.connectedSsid.value = "HomeNet"
        advanceTimeBy(10_000)
        wifi.connectedSsid.value = null
        advanceTimeBy(60_001)
        assertEquals(HomePresence.AWAY, seen.last())
        assertTrue(location.requests.isEmpty())
    }

    @Test
    fun `place is watched with low-power fixes while radios do not say home`() = runTest {
        val seen = watch(GuardHome(place = center, wifiSsids = setOf("HomeNet")))
        assertEquals(1, location.requests.size)
        assertEquals(FixQuality.LOW_POWER, location.requests.single().quality)
        assertEquals(300_000, location.requests.single().intervalMs)
        location.push(northOf(center, 20.0))
        runCurrent()
        assertEquals(HomePresence.HOME, seen.last())
        location.push(northOf(center, 1_000.0))
        runCurrent()
        assertEquals(HomePresence.AWAY, seen.last())
    }

    @Test
    fun `radios deciding not-home keep the place watch and what it knows`() = runTest {
        val seen = watch(GuardHome(place = center, wifiSsids = setOf("HomeNet")))
        location.push(northOf(center, 20.0))
        runCurrent()
        advanceTimeBy(settings.awayGraceMs + 1)
        assertEquals(1, location.requests.size)
        assertEquals(HomePresence.HOME, seen.last())
    }

    @Test
    fun `switching a feature does not restart detection`() = runTest {
        val store = InMemoryGuardStore(GuardState(GuardMode.AUTO, GuardHome(place = center)))
        val config = MutableStateFlow(settings)
        val detector = HomeDetector(store, wifi, bluetooth, location, config)
        backgroundScope.launch { detector.presence.collect {} }
        runCurrent()
        config.value = settings.copy(features = mapOf("alpr" to false), pauseInSaver = true)
        runCurrent()
        assertEquals(1, location.requests.size)
    }

    @Test
    fun `home wifi stops location fixes`() = runTest {
        val seen = watch(GuardHome(place = center, wifiSsids = setOf("HomeNet")))
        wifi.connectedSsid.value = "HomeNet"
        runCurrent()
        assertEquals(HomePresence.HOME, seen.last())
        // The place watch was cancelled: a far fix changes nothing.
        location.push(northOf(center, 5_000.0))
        runCurrent()
        assertEquals(HomePresence.HOME, seen.last())
    }

    @Test
    fun `a home bluetooth device counts as home`() = runTest {
        val car = dev.companion.domain.model.BluetoothDeviceRef("AA:BB:CC:DD:EE:FF", "Speaker")
        val seen = watch(GuardHome(bluetoothDevices = setOf(car)))
        bluetooth.connectedDevices.value = setOf(car)
        runCurrent()
        assertEquals(HomePresence.HOME, seen.last())
    }
}
