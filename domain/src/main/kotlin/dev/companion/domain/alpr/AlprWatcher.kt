package dev.companion.domain.alpr

import dev.companion.domain.model.AlprAlert
import dev.companion.domain.model.AlprArea
import dev.companion.domain.model.AlprCamera
import dev.companion.domain.model.AlprMapResult
import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.PowerTier
import dev.companion.domain.network.NetworkPolicy
import dev.companion.domain.port.AlprAlerts
import dev.companion.domain.port.AlprCache
import dev.companion.domain.port.AlprMap
import dev.companion.domain.port.ConnectivityMonitor
import dev.companion.domain.port.GuardedFeature
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.TextToSpeech
import dev.companion.domain.reminders.Geo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Plate-reader camera alerts (F13, ADR-0027), run by the security guard
 * (ADR-0020) while it is active and `guard.json` `features.alpr` is on.
 *
 * - Cameras come from OpenStreetMap through [map], for a circle around a
 *   grid point near you ([AlprAreaPolicy]), and are kept in [cache] so
 *   warnings work offline. A missing area is downloaded whenever online; a
 *   stale one waits for the data saver to be off (ADR-0018) unless
 *   `refreshWhenSavingData`. At most one download per `retryAfterMs`.
 * - Each fix goes through [AlprApproach]; a due warning is shown through
 *   [alerts] and spoken through [speech].
 * - The next fix is requested per [AlprFixPolicy] and the power tier.
 *
 * Fixes and the direction of travel stay in memory; nothing about where you
 * are is stored except the snapped centre of the cached area.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class AlprWatcher(
    private val location: LocationSource,
    private val map: AlprMap,
    private val cache: AlprCache,
    private val alerts: AlprAlerts,
    private val speech: TextToSpeech?,
    private val connectivity: ConnectivityMonitor,
    private val settings: SettingsRepository,
    private val powerTier: Flow<PowerTier> = flowOf(PowerTier.NORMAL),
    private val clock: () -> Long = System::currentTimeMillis,
    private val onError: (Exception) -> Unit = {},
) : GuardedFeature {
    override val id: String = AlprSettings.FEATURE_ID

    /**
     * When the next download may start. Kept on the watcher rather than per
     * run, so the guard switching off and on does not bypass the back-off.
     */
    @Volatile private var nextDownloadAt = Long.MIN_VALUE

    override suspend fun run() {
        settings.settings
            .map { it.alpr.enabled }
            .distinctUntilChanged()
            .collectLatest { enabled -> if (enabled) watch() }
    }

    private suspend fun watch() = coroutineScope {
        val config = settings.settings.stateIn(this)
        val tier = powerTier.distinctUntilChanged().stateIn(this)
        val session = Session(this, config, tier, loadCache())
        launch {
            combine(tier, config.map { it.alpr }.distinctUntilChanged()) { _, _ -> }.collect { session.retune() }
        }
        // A new area changes the nearest camera: retune now rather than at the next fix, which may be minutes away.
        launch { session.area.drop(1).collect { session.areaChanged() } }
        location
            .statusChanges()
            .distinctUntilChanged()
            .flatMapLatest { status ->
                if (status ==
                    LocationStatus.READY
                ) {
                    session.request.flatMapLatest { location.fixes(it) }
                } else {
                    emptyFlow()
                }
            }.collect { session.onFix(it) }
    }

    /**
     * One run's state. Fixes are handled one at a time; the download and the
     * tier and config collectors read the shared fields, hence @Volatile.
     */
    private inner class Session(
        private val scope: CoroutineScope,
        private val config: StateFlow<CompanionSettings>,
        private val tier: StateFlow<PowerTier>,
        cached: AlprArea?,
    ) {
        val area = MutableStateFlow(cached)
        private var state = AlprWatchState()

        @Volatile private var nearestMeters: Double? = null

        @Volatile private var lastFix: LocationFix? = null
        private var download: Job? = null

        val request = MutableStateFlow(AlprFixPolicy.requestFor(null, tier.value, config.value.alpr))

        fun retune() {
            request.value = AlprFixPolicy.requestFor(nearestMeters, tier.value, config.value.alpr)
        }

        fun areaChanged() {
            lastFix?.let { nearestMeters = conservativeNearest(it, config.value.alpr) }
            retune()
        }

        suspend fun onFix(fix: LocationFix) {
            val now = clock()
            val current = config.value
            val alpr = current.alpr
            // A 5 km grid cell does not need a precise fix: download on any fix good to half the edge margin.
            if (fix.accuracyMeters <= maxOf(alpr.maxFixAccuracyMeters, alpr.edgeMarginMeters / 2)) {
                maybeDownload(fix.point, now, current)
            }
            lastFix = fix
            val step = AlprApproach.step(state, fix, area.value?.cameras.orEmpty(), alpr)
            if (step == null) {
                // Too rough to warn on, but still pace the next fix as if the nearest camera were as close as it might be.
                nearestMeters = conservativeNearest(fix, alpr)
                retune()
                return
            }
            state = step.state
            nearestMeters = step.nearestMeters
            retune()
            step.alert?.let { announce(it, alpr) }
        }

        /** The closest any included camera could be, given the fix's error. */
        private fun conservativeNearest(fix: LocationFix, alpr: AlprSettings): Double? = area.value
            ?.cameras
            ?.asSequence()
            ?.filter { alpr.includes(it) }
            ?.minOfOrNull { (Geo.distanceMeters(fix.point, it.point) - fix.accuracyMeters).coerceAtLeast(0.0) }

        private fun maybeDownload(at: GeoPoint, now: Long, current: CompanionSettings) {
            val alpr = current.alpr
            if (download?.isActive == true || now < nextDownloadAt) return
            val need = AlprAreaPolicy.need(area.value, at, now, alpr)
            if (need == AreaNeed.NONE) return
            val network = connectivity.connectivity.value
            if (!NetworkPolicy.isOnline(network, current.network)) return
            if (need == AreaNeed.STALE &&
                NetworkPolicy.isSavingData(network, current.network) &&
                !alpr.refreshWhenSavingData
            ) {
                return
            }
            // Any attempt, good or bad, waits retryAfterMs before the next: kind to a shared, free server.
            nextDownloadAt = now + alpr.retryAfterMs
            val center = AlprAreaPolicy.centerFor(at, alpr)
            download = scope.launch { fetch(center, alpr) }
        }

        private suspend fun fetch(center: GeoPoint, alpr: AlprSettings) {
            val result =
                try {
                    map.camerasNear(center, alpr.areaRadiusMeters)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e)
                    return
                }
            if (result !is AlprMapResult.Ok) return
            val fresh =
                AlprArea(center, alpr.areaRadiusMeters, clock(), nearestFirst(result.cameras, center, alpr.maxCameras))
            area.value = fresh
            try {
                cache.save(fresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Still used from memory for this run.
                onError(e)
            }
        }

        private suspend fun announce(alert: AlprAlert, alpr: AlprSettings) {
            val text = AlprMessages.spoken(alert, alpr.units)
            if (alpr.notify) {
                guarded { alerts.show(alert, text) }
            }
            if (alpr.speak) {
                speech?.let { guarded { it.speak(text) } }
            }
        }
    }

    private suspend fun loadCache(): AlprArea? = try {
        cache.load()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e)
        null
    }

    private suspend fun guarded(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
    }

    internal companion object {
        /** Keeps the [limit] cameras nearest [center]. */
        fun nearestFirst(cameras: List<AlprCamera>, center: GeoPoint, limit: Int): List<AlprCamera> =
            if (cameras.size <=
                limit
            ) {
                cameras
            } else {
                cameras.sortedBy { Geo.distanceMeters(center, it.point) }.take(limit)
            }
    }
}
