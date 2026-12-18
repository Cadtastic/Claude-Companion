package dev.companion.domain.power

import dev.companion.domain.model.PowerSettings
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.model.PowerTier
import dev.companion.domain.port.BatterySaver
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * One answer to "how hard should we save power right now?" for every feature
 * (ADR-0019), the way `NetworkPolicy` answers it for data. The rules are in
 * [tierFor]; [tier] applies them to the live battery, battery saver and
 * settings.
 */
public class PowerPolicy(power: PowerMonitor, systemSaver: BatterySaver, settings: SettingsRepository) {
    /**
     * The current tier on collection, then every change. Both ports emit
     * their current state on collection, so the first value is already real.
     */
    public val tier: Flow<PowerTier> =
        combine(
            power.status,
            systemSaver.active,
            settings.settings.map {
                it.power
            },
        ) { status, saverOn, config -> tierFor(status, saverOn, config) }
            .distinctUntilChanged()

    /**
     * The policy seen as a battery saver: active in any tier but
     * [PowerTier.NORMAL]. Lets features written against [BatterySaver]
     * (motion gestures) follow the policy without changes.
     */
    public fun asBatterySaver(): BatterySaver = object : BatterySaver {
        override val active: Flow<Boolean> = tier.map { it != PowerTier.NORMAL }.distinctUntilChanged()
    }

    public companion object {
        /**
         * Charging is always [PowerTier.NORMAL]. Otherwise the battery level
         * picks the tier, and the system battery saver lifts NORMAL to SAVER
         * when [PowerSettings.followSystemSaver] is on. An unknown level counts
         * as full.
         */
        public fun tierFor(status: PowerStatus, systemSaverOn: Boolean, settings: PowerSettings): PowerTier {
            if (status.charging) return PowerTier.NORMAL
            val level = status.batteryPercent ?: return saverOrNormal(systemSaverOn, settings)
            return when {
                level <= settings.criticalBelowPercent -> PowerTier.CRITICAL
                level <= settings.saverBelowPercent -> PowerTier.SAVER
                else -> saverOrNormal(systemSaverOn, settings)
            }
        }

        private fun saverOrNormal(systemSaverOn: Boolean, settings: PowerSettings): PowerTier =
            if (systemSaverOn && settings.followSystemSaver) PowerTier.SAVER else PowerTier.NORMAL
    }
}
