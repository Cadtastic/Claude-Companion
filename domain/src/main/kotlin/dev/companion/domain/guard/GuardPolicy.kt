package dev.companion.domain.guard

import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardReason
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardStatus
import dev.companion.domain.model.HomePresence
import dev.companion.domain.model.PowerTier
import dev.companion.domain.port.GuardStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn

/**
 * The security guard's master switch (F12, ADR-0020): one answer to "may
 * battery-heavy security features run now?". It combines the switch
 * position, home presence for auto mode, and the power tier (ADR-0019).
 * The rules are pure ([fixedStatus], [autoStatus]); home presence is only
 * collected, and so location only used, when auto mode needs it.
 *
 * Give [sharingScope] (an app-wide scope) so the service, the runtime and
 * the screen share one status pipeline, and so one home detection: each
 * collection of an unshared [status] runs its own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class GuardPolicy(
    private val store: GuardStore,
    private val home: HomeDetector,
    tier: Flow<PowerTier>,
    private val settings: Flow<GuardSettings>,
    sharingScope: CoroutineScope? = null,
) {
    private val mode: Flow<GuardMode> = store.state.map { it.mode }.distinctUntilChanged()

    /** The current status on collection, then every change. */
    public val status: Flow<GuardStatus> =
        combine(mode, tier.distinctUntilChanged(), settings.distinctUntilChanged()) { mode, tier, config ->
            fixedStatus(mode, tier, config)
        }
            // A tier or config change that leaves auto mode running must not restart home detection.
            .distinctUntilChanged()
            .flatMapLatest { fixed -> fixed?.let { flowOf(it) } ?: autoStatuses() }
            .distinctUntilChanged()
            .let { cold -> sharingScope?.let { share(cold, it) } ?: cold }

    /**
     * True while the switch is not off and the guard is enabled in config.
     * The guard's background work (home detection, guarded features) only
     * needs to run while this holds.
     */
    public val switchedOn: Flow<Boolean> =
        combine(mode, settings) { mode, config -> config.enabled && mode != GuardMode.OFF }.distinctUntilChanged()

    /**
     * A shared flow never passes an upstream error to its subscribers: it would just stop, leaving every
     * subscriber waiting. So a failure is retried after a pause. A stale value is never replayed to a new
     * subscription once sharing has stopped, so nobody acts on "at home" from hours ago.
     */
    private fun share(cold: Flow<GuardStatus>, scope: CoroutineScope): Flow<GuardStatus> = cold
        .retryWhen { _, _ ->
            delay(RETRY_DELAY_MS)
            true
        }.shareIn(scope, SharingStarted.WhileSubscribed(SHARE_STOP_TIMEOUT_MS, replayExpirationMillis = 0), 1)

    private fun autoStatuses(): Flow<GuardStatus> =
        store.state.map { it.home.isSet }.distinctUntilChanged().flatMapLatest { homeSet ->
            if (homeSet) home.presence.map { autoStatus(true, it) } else flowOf(autoStatus(false, HomePresence.UNKNOWN))
        }

    public companion object {
        /** How long a shared status keeps home detection alive after its last subscriber leaves. */
        public const val SHARE_STOP_TIMEOUT_MS: Long = 5_000

        /** Pause before a failed shared status pipeline starts again. */
        public const val RETRY_DELAY_MS: Long = 30_000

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
