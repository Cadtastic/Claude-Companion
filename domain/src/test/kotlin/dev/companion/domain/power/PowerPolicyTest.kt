package dev.companion.domain.power

import dev.companion.domain.fake.FakeBatterySaver
import dev.companion.domain.fake.FakePowerMonitor
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.PowerSettings
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.model.PowerTier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PowerPolicyTest {
    private val defaults = PowerSettings()

    private fun tier(
        percent: Int?,
        charging: Boolean = false,
        saver: Boolean = false,
        settings: PowerSettings = defaults,
    ) = PowerPolicy.tierFor(PowerStatus(charging, percent), saver, settings)

    @Test
    fun `battery level picks the tier`() {
        assertEquals(PowerTier.NORMAL, tier(80))
        assertEquals(PowerTier.NORMAL, tier(31))
        assertEquals(PowerTier.SAVER, tier(30))
        assertEquals(PowerTier.SAVER, tier(11))
        assertEquals(PowerTier.CRITICAL, tier(10))
        assertEquals(PowerTier.CRITICAL, tier(0))
    }

    @Test
    fun `charging is always normal`() {
        assertEquals(PowerTier.NORMAL, tier(5, charging = true, saver = true))
    }

    @Test
    fun `system battery saver lifts normal to saver unless ignored`() {
        assertEquals(PowerTier.SAVER, tier(80, saver = true))
        assertEquals(PowerTier.CRITICAL, tier(5, saver = true))
        assertEquals(PowerTier.NORMAL, tier(80, saver = true, settings = defaults.copy(followSystemSaver = false)))
    }

    @Test
    fun `unknown level counts as full`() {
        assertEquals(PowerTier.NORMAL, tier(null))
        assertEquals(PowerTier.SAVER, tier(null, saver = true))
    }

    @Test
    fun `critical threshold above saver threshold is rejected`() {
        assertFailsWith<IllegalArgumentException> { PowerSettings(saverBelowPercent = 10, criticalBelowPercent = 20) }
    }

    @Test
    fun `tier follows battery, saver and settings live`() = runTest {
        val power = FakePowerMonitor(PowerStatus(charging = false, batteryPercent = 80))
        val saver = FakeBatterySaver()
        val settings = FakeSettingsRepository(testSettings())
        val policy = PowerPolicy(power, saver, settings)

        assertEquals(PowerTier.NORMAL, policy.tier.first())
        saver.active.value = true
        assertEquals(PowerTier.SAVER, policy.tier.first())
        assertTrue(policy.asBatterySaver().active.first())
        power.status.value = PowerStatus(charging = true, batteryPercent = 80)
        assertEquals(PowerTier.NORMAL, policy.tier.first())
        assertFalse(policy.asBatterySaver().active.first())
        power.status.value = PowerStatus(charging = false, batteryPercent = 50)
        settings.settings.value = testSettings().let { it.copy(power = it.power.copy(saverBelowPercent = 60)) }
        assertEquals(PowerTier.SAVER, policy.tier.first())
    }
}
