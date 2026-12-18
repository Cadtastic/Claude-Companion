package dev.companion.domain.guard

import dev.companion.domain.model.GuardSettings
import dev.companion.domain.port.GuardedFeature
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.launch

/**
 * Starts and stops the guarded features as the guard turns on and off
 * (ADR-0020). Each feature runs while the guard is active and its own
 * switch in `guard.json` is on. One status subscription is shared by all
 * features, so home detection asks for location once.
 *
 * Turning on waits [settleMs] first, so a status that flickers on and off
 * (for example at start-up, before home Wi-Fi is seen) does not start and
 * cancel every feature. Turning off is immediate.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class GuardRuntime(
    private val policy: GuardPolicy,
    private val features: Set<GuardedFeature>,
    private val settings: Flow<GuardSettings>,
    private val settleMs: Long = DEFAULT_SETTLE_MS,
    private val onFeatureError: (featureId: String, error: Exception) -> Unit = { _, _ -> },
) {
    /** Whether the guard's background work should run at all: a feature exists and the switch is on. */
    public val needed: Flow<Boolean> =
        if (features.isEmpty()) flowOf(false) else policy.switchedOn

    /** Runs until the switch is turned off (or cancelled); returns at once when [needed] is false. */
    public suspend fun run() {
        if (features.isEmpty() || !policy.switchedOn.first()) return
        coroutineScope {
            val work =
                launch {
                    val gate =
                        combine(policy.status, settings) { status, config -> status to config }
                            .shareIn(this, SharingStarted.WhileSubscribed(), replay = 1)
                    for (feature in features) {
                        launch {
                            gate
                                .map { (status, config) -> status.active && config.featureEnabled(feature.id) }
                                .distinctUntilChanged()
                                .collectLatest { on ->
                                    if (on) {
                                        delay(settleMs)
                                        runFeature(feature)
                                    }
                                }
                        }
                    }
                }
            policy.switchedOn.first { !it }
            work.cancelAndJoin()
        }
    }

    private suspend fun runFeature(feature: GuardedFeature) {
        try {
            feature.run()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onFeatureError(feature.id, e)
        }
    }

    public companion object {
        public const val DEFAULT_SETTLE_MS: Long = 3_000
    }
}
