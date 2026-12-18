package dev.companion.domain.guard

import dev.companion.domain.fake.FakeBluetoothPresence
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeWifiPresence
import dev.companion.domain.fake.InMemoryGuardStore
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardReason
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardState
import dev.companion.domain.model.GuardStatus
import dev.companion.domain.model.HomePresence
import dev.companion.domain.model.PowerTier
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GuardPolicyTest {
    private val defaults = GuardSettings()

    @Test
    fun `config and the switch come before power`() {
        assertEquals(
            GuardReason.DISABLED_IN_CONFIG,
            GuardPolicy.fixedStatus(GuardMode.ON, PowerTier.NORMAL, GuardSettings(enabled = false))?.reason,
        )
        assertEquals(
            GuardStatus(false, GuardReason.SWITCHED_OFF),
            GuardPolicy.fixedStatus(GuardMode.OFF, PowerTier.CRITICAL, defaults),
        )
    }

    @Test
    fun `critical battery pauses, saver only when asked`() {
        assertEquals(
            GuardReason.BATTERY_CRITICAL,
            GuardPolicy.fixedStatus(GuardMode.ON, PowerTier.CRITICAL, defaults)?.reason,
        )
        assertEquals(
            GuardStatus(true, GuardReason.SWITCHED_ON),
            GuardPolicy.fixedStatus(GuardMode.ON, PowerTier.SAVER, defaults),
        )
        assertEquals(
            GuardReason.BATTERY_SAVER,
            GuardPolicy.fixedStatus(GuardMode.ON, PowerTier.SAVER, GuardSettings(pauseInSaver = true))?.reason,
        )
        assertEquals(
            GuardStatus(true, GuardReason.SWITCHED_ON),
            GuardPolicy.fixedStatus(GuardMode.ON, PowerTier.CRITICAL, GuardSettings(pauseWhenCritical = false)),
        )
    }

    @Test
    fun `auto needs presence unless paused`() {
        assertNull(GuardPolicy.fixedStatus(GuardMode.AUTO, PowerTier.NORMAL, defaults))
        assertEquals(
            GuardReason.BATTERY_CRITICAL,
            GuardPolicy.fixedStatus(GuardMode.AUTO, PowerTier.CRITICAL, defaults)?.reason,
        )
    }

    @Test
    fun `auto is off only at home and fails closed otherwise`() {
        assertEquals(GuardStatus(true, GuardReason.NO_HOME_SET), GuardPolicy.autoStatus(false, HomePresence.HOME))
        assertEquals(GuardStatus(false, GuardReason.AT_HOME), GuardPolicy.autoStatus(true, HomePresence.HOME))
        assertEquals(GuardStatus(true, GuardReason.AWAY), GuardPolicy.autoStatus(true, HomePresence.AWAY))
        assertEquals(GuardStatus(true, GuardReason.HOME_UNKNOWN), GuardPolicy.autoStatus(true, HomePresence.UNKNOWN))
    }

    @Test
    fun `off and on never ask for location`() = runTest {
        val location = FakeLocationSource()
        val store = InMemoryGuardStore(GuardState(GuardMode.ON, GuardHome(place = GeoPoint(1.0, 1.0))))
        val policy = policy(store, location)
        assertEquals(GuardReason.SWITCHED_ON, policy.status.first().reason)
        store.update { it.copy(mode = GuardMode.OFF) }
        assertEquals(GuardReason.SWITCHED_OFF, policy.status.first().reason)
        assertTrue(location.requests.isEmpty())
    }

    @Test
    fun `auto at home wifi is paused without location`() = runTest {
        val location = FakeLocationSource()
        val store = InMemoryGuardStore(GuardState(GuardMode.AUTO, GuardHome(wifiSsids = setOf("HomeNet"))))
        val policy = policy(store, location, wifi = FakeWifiPresence("HomeNet"))
        assertEquals(GuardStatus(false, GuardReason.AT_HOME), policy.status.first { it.reason == GuardReason.AT_HOME })
        assertTrue(location.requests.isEmpty())
    }

    @Test
    fun `a tier change that keeps auto running does not restart home detection`() = runTest {
        val location = FakeLocationSource()
        val store = InMemoryGuardStore(GuardState(GuardMode.AUTO, GuardHome(place = GeoPoint(1.0, 1.0))))
        val tier = MutableStateFlow(PowerTier.NORMAL)
        val policy = policy(store, location, tier = tier)
        val job = backgroundScope.launch { policy.status.collect {} }
        runCurrent()
        tier.value = PowerTier.SAVER
        runCurrent()
        assertEquals(1, location.requests.size)
        job.cancel()
    }

    @Test
    fun `a shared status runs one home detection for every subscriber`() = runTest {
        val location = FakeLocationSource()
        val store = InMemoryGuardStore(GuardState(GuardMode.AUTO, GuardHome(place = GeoPoint(1.0, 1.0))))
        val settings = MutableStateFlow(defaults)
        val detector = HomeDetector(store, FakeWifiPresence(), FakeBluetoothPresence(), location, settings)
        val policy = GuardPolicy(store, detector, MutableStateFlow(PowerTier.NORMAL), settings, backgroundScope)
        backgroundScope.launch { policy.status.collect {} }
        backgroundScope.launch { policy.status.collect {} }
        runCurrent()
        assertEquals(1, location.requests.size)
    }

    @Test
    fun `switchedOn follows the switch and config`() = runTest {
        val store = InMemoryGuardStore(GuardState(GuardMode.AUTO))
        val settings = MutableStateFlow(defaults)
        val policy = policy(store, FakeLocationSource(), settings = settings)
        assertTrue(policy.switchedOn.first())
        settings.value = GuardSettings(enabled = false)
        assertFalse(policy.switchedOn.first())
        settings.value = defaults
        store.update { it.copy(mode = GuardMode.OFF) }
        assertFalse(policy.switchedOn.first())
    }

    private fun policy(
        store: InMemoryGuardStore,
        location: FakeLocationSource,
        wifi: FakeWifiPresence = FakeWifiPresence(),
        tier: MutableStateFlow<PowerTier> = MutableStateFlow(PowerTier.NORMAL),
        settings: MutableStateFlow<GuardSettings> = MutableStateFlow(defaults),
    ): GuardPolicy =
        GuardPolicy(store, HomeDetector(store, wifi, FakeBluetoothPresence(), location, settings), tier, settings)
}
