package dev.companion.domain.trackers

import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.FixRequest
import dev.companion.domain.model.PowerTier
import dev.companion.domain.model.ScanPower
import dev.companion.domain.model.ScannerStatus
import dev.companion.domain.model.SoundResult
import dev.companion.domain.model.SuspectTracker
import dev.companion.domain.model.TrackerSettings
import dev.companion.domain.model.TrackerSighting
import dev.companion.domain.port.GuardedFeature
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.TrackerAlerts
import dev.companion.domain.port.TrackerIgnoreStore
import dev.companion.domain.port.TrackerScanner
import dev.companion.domain.port.TrackerSoundPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Unknown tracker detection (F14, ADR-0026), run by the security guard
 * (ADR-0020) while it is active.
 *
 * Listens passively for tracker advertisements with the radio's own filters,
 * and asks for location only while a tag has been heard recently, so a
 * walk with no tags around costs no GPS at all. Power follows `PowerPolicy`
 * (ADR-0019): the normal tier scans continuously at low power, restarting
 * every [TrackerSettings.scanWindowMs]; the saver and critical tiers scan in
 * short windows with long pauses and use low-power fixes.
 *
 * Nothing it hears leaves the device: no addresses, places or alerts are
 * sent to Claude or anywhere else.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class UnknownTrackerWatch(
    private val scanner: TrackerScanner,
    private val location: LocationSource,
    private val alerts: TrackerAlerts,
    private val ignoreStore: TrackerIgnoreStore,
    private val sound: TrackerSoundPlayer,
    private val powerTier: Flow<PowerTier>,
    private val settings: Flow<TrackerSettings>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val onError: (Exception) -> Unit = {},
) : GuardedFeature {
    override val id: String = FEATURE_ID

    private val lock = Mutex()
    private var detector: FollowingDetector? = null

    /** Counts runs, so track ids (and the notifications keyed by them) never repeat across runs. */
    private var runs = 0L

    private val mutableSuspects = MutableStateFlow<List<SuspectTracker>>(emptyList())

    /** Tags that seem to be following you, most recently heard first. Kept until the next watch starts. */
    public val suspects: StateFlow<List<SuspectTracker>> = mutableSuspects.asStateFlow()

    private val mutableScannerStatus = MutableStateFlow<ScannerStatus?>(null)

    /** The scanner's state while the watch runs; null while it is not running. */
    public val scannerStatus: StateFlow<ScannerStatus?> = mutableScannerStatus.asStateFlow()

    override suspend fun run() {
        try {
            settings.distinctUntilChanged().collectLatest { config -> watch(config) }
        } finally {
            mutableScannerStatus.value = null
        }
    }

    /** Stops alerting about [suspect], by every address it has used, and remembers that on the device. */
    public suspend fun ignore(suspect: SuspectTracker) {
        val keys =
            lock.withLock { detector?.ignoreKeys(suspect.id) }.orEmpty() +
                FollowingDetector.ignoreKey(suspect.kind, suspect.address)
        ignoreStore.update { current -> (current + keys).toList().takeLast(MAX_IGNORED).toSet() }
    }

    /** Forgets every ignored tag. */
    public suspend fun clearIgnored() {
        ignoreStore.clearAll()
    }

    /** Asks [suspect] to play its sound, where its format allows a non-owner to. */
    public suspend fun playSound(suspect: SuspectTracker): SoundResult {
        if (!suspect.canPlaySound) return SoundResult.NOT_SUPPORTED
        return try {
            sound.playSound(suspect.address)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
            SoundResult.UNREACHABLE
        }
    }

    private suspend fun watch(config: TrackerSettings) = coroutineScope {
        val detector = lock.withLock {
            FollowingDetector(config, idPrefix = "r${runs++}t").also {
                this@UnknownTrackerWatch.detector =
                    it
            }
        }
        val wantsFixes = MutableStateFlow(false)

        launch {
            ignoreStore.ignored.collect { keys ->
                lock.withLock {
                    detector.ignored = keys
                    publish(detector)
                }
            }
        }
        launch {
            while (true) {
                delay(PRUNE_INTERVAL_MS)
                lock.withLock {
                    detector.prune(clock())
                    wantsFixes.value = detector.wantsFixes(clock())
                    publish(detector)
                }
            }
        }
        launch {
            combine(wantsFixes, powerTier.distinctUntilChanged()) { wanted, tier -> if (wanted) tier else null }
                .distinctUntilChanged()
                .collectLatest { tier ->
                    if (tier != null) {
                        // The stream ends when location is switched off; keep asking while a tag is around.
                        while (true) {
                            location.fixes(fixRequest(config, tier)).collect { fix ->
                                val due = lock.withLock { detector.onFix(fix).also { publish(detector) } }
                                due.forEach { alert(it) }
                            }
                            delay(UNAVAILABLE_RETRY_MS)
                        }
                    }
                }
        }
        powerTier.distinctUntilChanged().collectLatest { tier -> scanLoop(config, tier, detector, wantsFixes) }
    }

    private suspend fun scanLoop(
        config: TrackerSettings,
        tier: PowerTier,
        detector: FollowingDetector,
        wantsFixes: MutableStateFlow<Boolean>,
    ) {
        val normal = tier == PowerTier.NORMAL
        val window = if (normal) config.scanWindowMs else config.saverScanWindowMs
        val pause = if (normal) config.scanPauseMs else config.saverScanPauseMs
        val power = if (normal) config.scanPower else ScanPower.LOW_POWER
        // Batching would hold back the end of a short window, and stopping the scan drops what is held.
        val reportDelay = if (normal) config.reportDelayMs else 0L
        lock.withLock { detector.scanPauseMs = pause }
        while (true) {
            val status = scanner.status()
            mutableScannerStatus.value = status
            if (status != ScannerStatus.READY) {
                delay(UNAVAILABLE_RETRY_MS)
                continue
            }
            val timedOut =
                withTimeoutOrNull(window) {
                    scanner.scan(power, reportDelay).collect { advert ->
                        val sighting = TrackerAdvertParser.parse(advert) ?: return@collect
                        if (!wanted(sighting, config)) return@collect
                        val due =
                            lock.withLock {
                                detector.observe(sighting).also {
                                    wantsFixes.value = detector.wantsFixes(clock())
                                    publish(detector)
                                }
                            }
                        due.forEach { alert(it) }
                    }
                } == null
            // A scan that ended by itself means the radio became unavailable: wait before asking again.
            delay(if (timedOut) pause else maxOf(pause, UNAVAILABLE_RETRY_MS))
        }
    }

    private fun wanted(sighting: TrackerSighting, config: TrackerSettings): Boolean = sighting.kind in config.kinds &&
        sighting.rssi >= config.minRssiDbm &&
        (sighting.separated != false || config.includeNearOwner)

    private fun publish(detector: FollowingDetector) {
        mutableSuspects.value = detector.suspects()
    }

    private suspend fun alert(suspect: SuspectTracker) {
        try {
            alerts.alert(suspect)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e)
        }
    }

    public companion object {
        /** The key in `guard.json` `features`. */
        public const val FEATURE_ID: String = "trackers"
        private const val PRUNE_INTERVAL_MS = 60_000L
        private const val UNAVAILABLE_RETRY_MS = 60_000L
        private const val MAX_IGNORED = 500

        /** Balanced fixes normally; low-power and half as often when saving battery. */
        public fun fixRequest(config: TrackerSettings, tier: PowerTier): FixRequest = if (tier == PowerTier.NORMAL) {
            FixRequest(config.fixIntervalMs, 0f, FixQuality.BALANCED)
        } else {
            FixRequest(config.fixIntervalMs * 2, 0f, FixQuality.LOW_POWER)
        }
    }
}
