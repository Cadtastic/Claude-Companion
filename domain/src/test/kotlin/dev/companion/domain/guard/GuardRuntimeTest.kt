package dev.companion.domain.guard

import dev.companion.domain.fake.FakeBluetoothPresence
import dev.companion.domain.fake.FakeGuardedFeature
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeWifiPresence
import dev.companion.domain.fake.InMemoryGuardStore
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardState
import dev.companion.domain.model.PowerTier
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class GuardRuntimeTest {
    private val store = InMemoryGuardStore(GuardState(GuardMode.ON))
    private val settings = MutableStateFlow(GuardSettings())
    private val tier = MutableStateFlow(PowerTier.NORMAL)
    private val wifi = FakeWifiPresence()
    private val alpr = FakeGuardedFeature("alpr")
    private val trackers = FakeGuardedFeature("trackers")
    private val errors = mutableListOf<String>()

    private fun runtime(features: Set<FakeGuardedFeature> = setOf(alpr, trackers)): GuardRuntime {
        val detector = HomeDetector(store, wifi, FakeBluetoothPresence(), FakeLocationSource(), settings)
        val policy = GuardPolicy(store, detector, tier, settings)
        return GuardRuntime(policy, features, settings, settleMs = 1_000) { id, _ -> errors += id }
    }

    private fun TestScope.start(runtime: GuardRuntime) = backgroundScope.launch { runtime.run() }

    @Test
    fun `features start after the settle delay while on`() = runTest {
        start(runtime())
        advanceTimeBy(999)
        assertFalse(alpr.running.value)
        advanceTimeBy(2)
        assertTrue(alpr.running.value)
        assertTrue(trackers.running.value)
    }

    @Test
    fun `a feature switched off in config does not run`() = runTest {
        settings.value = GuardSettings(features = mapOf("trackers" to false))
        start(runtime())
        advanceTimeBy(2_000)
        assertTrue(alpr.running.value)
        assertFalse(trackers.running.value)
    }

    @Test
    fun `arriving home stops features, leaving starts them again`() = runTest {
        store.state.value = GuardState(GuardMode.AUTO, GuardHome(wifiSsids = setOf("HomeNet")))
        wifi.connectedSsid.value = "HomeNet"
        start(runtime())
        advanceTimeBy(5_000)
        assertFalse(alpr.running.value)
        assertEquals(0, alpr.starts)
        wifi.connectedSsid.value = null
        advanceTimeBy(GuardSettings.DEFAULT_AWAY_GRACE_MS + 1_001)
        assertTrue(alpr.running.value)
        wifi.connectedSsid.value = "HomeNet"
        runCurrent()
        assertFalse(alpr.running.value)
    }

    @Test
    fun `critical battery stops features`() = runTest {
        start(runtime())
        advanceTimeBy(1_001)
        tier.value = PowerTier.CRITICAL
        runCurrent()
        assertFalse(alpr.running.value)
    }

    @Test
    fun `switching off ends the run`() = runTest {
        val job = start(runtime())
        advanceTimeBy(1_001)
        store.update { it.copy(mode = GuardMode.OFF) }
        runCurrent()
        assertTrue(job.isCompleted)
        assertFalse(alpr.running.value)
    }

    @Test
    fun `a failing feature is reported and does not stop the others`() = runTest {
        alpr.failWith = IllegalStateException("boom")
        start(runtime())
        advanceTimeBy(1_001)
        assertEquals(listOf("alpr"), errors)
        assertTrue(trackers.running.value)
    }

    @Test
    fun `nothing to run without features or with the switch off`() = runTest {
        assertFalse(runtime(emptySet()).needed.first())
        store.state.value = GuardState(GuardMode.OFF)
        val runtime = runtime()
        assertFalse(runtime.needed.first())
        runtime.run() // returns at once
    }
}
