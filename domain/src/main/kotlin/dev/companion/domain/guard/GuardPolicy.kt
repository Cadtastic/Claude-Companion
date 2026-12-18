package dev.companion.domain.guard

import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardReason
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardStatus
import dev.companion.domain.model.HomePresence
import dev.companion.domain.model.PowerTier
import dev.companion.domain.port.GuardStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/**
 * The security guard's master switch (F12, ADR-0020): one answer to "may
 * battery-heavy security features run now?". It combines the switch
 * position, home presence for auto mode, and the power tier (ADR-0019).
 * The rules are pure ([fixedStatus], [autoStatus]); home presence is only
 * collected, and so location only used, when auto mode needs it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class GuardPolicy(
    private val store: GuardStore,
    private val home: HomeDetector,
    tier: Flow<PowerTier>,
    private val settings: Flow<GuardSettings>,
) {
    private val mode: Flow<GuardMode> = store.state.map { it.mode }.distinctUntilChanged()

    /** The current status on collection, then every change. */
    public val status: Flow<GuardStatus> =
        combine(mode, tier.distinctUntilChanged(), settings.distinctUntilChanged()) { mode, tier, config ->
            fixedStatus(mode, tier, config)
        }.flatMapLatest { fixed ->
            fixed?.let { flowOf(it) } ?: autoStatuses()
        }.distinctUntilChanged()

    /**
     * True while the switch is not off and the guard is enabled in config.
     * The guard's background work (home detection, guarded features) only
     * needs to run while this holds.
     */
    public val switchedOn: Flow<Boolean> =
        combine(mode, settings) { mode, config -> config.enabled && mode != GuardMode.OFF }.distinctUntilChanged()

    private fun autoStatuses(): Flow<GuardStatus> =
        store.state.map { it.home.isSet }.distinctUntilChanged().flatMapLatest { homeSet ->
            if (homeSet) home.presence.map { autoStatus(true, it) } else flowOf(autoStatus(false, HomePresence.UNKNOWN))
        }

    public companion object {
        /**
         * The status when home presence does not matter, or null when it does
         * (auto mode with nothing pausing it). Config and the switch come
         * first, then power: a paused guard never asks for location.
         */
        public fun fixedStatus(mode: GuardMode, tier: PowerTier, settings: GuardSettings): GuardStatus? = when {
            !settings.enabled -> GuardStatus(false, GuardReason.DISABLED_IN_CONFIG)
            mode == GuardMode.OFF -> GuardStatus(false, GuardReason.SWITCHED_OFF)
            tier == PowerTier.CRITICAL && settings.pauseWhenCritical ->
                GuardStatus(false, GuardReason.BATTERY_CRITICAL)
            tier == PowerTier.SAVER && settings.pauseInSaver -> GuardStatus(false, GuardReason.BATTERY_SAVER)
            mode == GuardMode.ON -> GuardStatus(true, GuardReason.SWITCHED_ON)
            else -> null
        }

        /**
         * Auto mode: off at home, on everywhere else. With no home rule, or
         * before any rule has decided, the guard stays on: a security feature
         * that fails closed is the safer default.
         */
        public fun autoStatus(homeSet: Boolean, presence: HomePresence): GuardStatus = when {
            !homeSet -> GuardStatus(true, GuardReason.NO_HOME_SET)
            presence == HomePresence.HOME -> GuardStatus(false, GuardReason.AT_HOME)
            presence == HomePresence.AWAY -> GuardStatus(true, GuardReason.AWAY)
            else -> GuardStatus(true, GuardReason.HOME_UNKNOWN)
        }
    }
}
