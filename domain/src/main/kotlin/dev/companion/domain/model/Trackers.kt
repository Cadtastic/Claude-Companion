package dev.companion.domain.model

/**
 * The tracker families the unknown tracker watch recognises (F14, ADR-0026).
 * Each is matched on its public Bluetooth advertisement; see
 * `TrackerAdvertParser` for the byte layouts.
 */
public enum class TrackerKind(public val label: String) {
    /** Apple Find My: AirTags and third-party Find My accessories. */
    FIND_MY("Find My tag (AirTag or similar)"),

    /** Google Find Hub (Find My Device network) tags. */
    FIND_HUB("Find Hub tag"),

    /** Samsung Galaxy SmartTag. */
    SMARTTAG("Samsung SmartTag"),

    /** Tile. */
    TILE("Tile"),

    /** Any other tag that follows the IETF DULT unwanted-tracking format. */
    DULT("Location tag"),
}

/**
 * One Bluetooth LE advertisement as the radio heard it, before any parsing.
 * Keys are the Bluetooth SIG company id (manufacturer data) and the 16-bit
 * service UUID (service data and the service UUID list).
 *
 * Holds byte arrays, so it is deliberately not a data class; it is never
 * compared or logged.
 */
public class BleAdvert(
    /** The advertiser's Bluetooth address as the system reports it, e.g. `AA:BB:CC:DD:EE:FF`. */
    public val address: String,
    public val rssi: Int,
    /** Wall-clock time the advertisement was received, in milliseconds. */
    public val timeMillis: Long,
    public val manufacturerData: Map<Int, ByteArray> = emptyMap(),
    public val serviceData: Map<Int, ByteArray> = emptyMap(),
    public val serviceUuids: Set<Int> = emptySet(),
) {
    override fun toString(): String = "BleAdvert(redacted)"
}

/** An advertisement recognised as a location tracker. */
public data class TrackerSighting(
    val address: String,
    val kind: TrackerKind,
    /**
     * True when the tag says it is away from its owner, false when it says
     * its owner is nearby, null when its format does not say.
     */
    val separated: Boolean?,
    /** The tag uses the DULT format, so a non-owner may ask it to play a sound. */
    val dult: Boolean,
    /** The tag's address is expected to change every few minutes even while separated. */
    val rotatesOften: Boolean,
    val rssi: Int,
    val timeMillis: Long,
) {
    override fun toString(): String = "TrackerSighting(kind=$kind, separated=$separated, rssi=$rssi)"
}

/**
 * A tracker that has been moving with you: seen at several places far
 * enough apart, over long enough. What the user is alerted about.
 */
public data class SuspectTracker(
    /** Stable for as long as the watch follows this tag, even across address changes. */
    val id: String,
    val kind: TrackerKind,
    /** The tag's latest address; what "play sound" and "ignore" act on. */
    val address: String,
    val firstSeenMillis: Long,
    val lastSeenMillis: Long,
    /** How many distinct places it was seen at. */
    val places: Int,
    /** The greatest distance between two of those places, in metres. */
    val spreadMeters: Int,
    val sightings: Int,
    /** Signal strength of the latest sighting; nearer is higher (less negative). */
    val lastRssi: Int,
    val canPlaySound: Boolean,
) {
    /** Hides the address: it identifies someone's tag. */
    override fun toString(): String = "SuspectTracker(kind=$kind, places=$places, spread=$spreadMeters)"
}

/** Whether the Bluetooth scanner can run right now. */
public enum class ScannerStatus {
    READY,

    /** The user has not granted the nearby devices (Bluetooth scan) permission. */
    NO_PERMISSION,

    /** Bluetooth is switched off. */
    BLUETOOTH_OFF,

    /** The device has no Bluetooth LE scanner. */
    UNSUPPORTED,
}

/** How hard the radio listens. Lower is kinder to the battery and hears less. */
public enum class ScanPower {
    /** The system's low-power scan: short listening windows, far apart. */
    LOW_POWER,

    /** Longer windows; hears more, costs more. */
    BALANCED,
}

/** The result of asking a tag to play its sound. */
public enum class SoundResult {
    STARTED,

    /** The tag does not support sound requests from non-owners. */
    NOT_SUPPORTED,

    /** The tag could not be reached; it may be out of range or have changed address. */
    UNREACHABLE,

    /** The tag refused (for example, it is near its owner again). */
    REFUSED,

    /** The nearby devices permission is missing. */
    NO_PERMISSION,
}

/** `config/trackers.json` (docs/configuration.md#unknown-trackers, ADR-0026). */
public data class TrackerSettings(
    /** Which tracker families to watch for. */
    val kinds: Set<TrackerKind> = TrackerKind.entries.toSet(),
    /** Also follow tags that say their owner is nearby (a family member's tag, usually). */
    val includeNearOwner: Boolean = false,
    /** Scan power in the normal power tier. */
    val scanPower: ScanPower = ScanPower.LOW_POWER,
    /** How long one scan runs before it is restarted (Android weakens scans that run too long). */
    val scanWindowMs: Long = DEFAULT_SCAN_WINDOW_MS,
    /** Pause between scans in the normal power tier. */
    val scanPauseMs: Long = 0,
    /** In the saver power tier, scan for this long... */
    val saverScanWindowMs: Long = DEFAULT_SAVER_SCAN_WINDOW_MS,
    /** ...then pause for this long. */
    val saverScanPauseMs: Long = DEFAULT_SAVER_SCAN_PAUSE_MS,
    /** Ask the radio to batch results for this long (0 = deliver at once). Saves wake-ups where supported. */
    val reportDelayMs: Long = DEFAULT_REPORT_DELAY_MS,
    /** Sightings weaker than this are ignored. */
    val minRssiDbm: Int = DEFAULT_MIN_RSSI_DBM,
    /** How often to ask for a location fix while a candidate tracker is around. */
    val fixIntervalMs: Long = DEFAULT_FIX_INTERVAL_MS,
    /** Fixes less accurate than this never count as a new place. */
    val maxFixAccuracyMeters: Int = DEFAULT_MAX_FIX_ACCURACY_METERS,
    /** Keep asking for fixes until this long after the last tag was heard. */
    val maxFixAgeMs: Long = DEFAULT_MAX_FIX_AGE_MS,
    /**
     * A fix places a tag only if the tag was heard within this long of it,
     * before or after, so fixes taken after you leave a tag behind (or before
     * you reach it) never count as places it was.
     */
    val pairWindowMs: Long = DEFAULT_PAIR_WINDOW_MS,
    /** A place counts as new when it is at least this far from every place the tag was seen before. */
    val placeSeparationMeters: Int = DEFAULT_PLACE_SEPARATION_METERS,
    /** Alert once a tag has been seen at this many distinct places... */
    val minPlaces: Int = DEFAULT_MIN_PLACES,
    /** ...spread at least this far apart... */
    val minSpreadMeters: Int = DEFAULT_MIN_SPREAD_METERS,
    /** ...over at least this long. */
    val minFollowMs: Long = DEFAULT_MIN_FOLLOW_MS,
    /** A tag not seen for this long is forgotten. */
    val forgetAfterMs: Long = DEFAULT_FORGET_AFTER_MS,
    /** A new address of the same kind within this long of an old one going quiet is the same tag (when unambiguous). */
    val linkGapMs: Long = DEFAULT_LINK_GAP_MS,
    /** Alert again about a tag still following after this long. */
    val realertAfterMs: Long = DEFAULT_REALERT_AFTER_MS,
    /** At most this many tags are followed at once; the stalest are dropped first. */
    val maxTracked: Int = DEFAULT_MAX_TRACKED,
) {
    init {
        require(scanWindowMs >= MIN_SCAN_WINDOW_MS) { "trackers scanWindowMs must be at least $MIN_SCAN_WINDOW_MS" }
        require(scanPauseMs >= 0) { "trackers scanPauseMs must not be negative" }
        require(saverScanWindowMs >= MIN_SCAN_WINDOW_MS) {
            "trackers saverScanWindowMs must be at least $MIN_SCAN_WINDOW_MS"
        }
        require(saverScanPauseMs >= 0) { "trackers saverScanPauseMs must not be negative" }
        require(reportDelayMs >= 0) { "trackers reportDelayMs must not be negative" }
        require(minRssiDbm in -127..0) { "trackers minRssiDbm must be between -127 and 0" }
        require(fixIntervalMs >= MIN_FIX_INTERVAL_MS) { "trackers fixIntervalMs must be at least $MIN_FIX_INTERVAL_MS" }
        require(maxFixAccuracyMeters > 0) { "trackers maxFixAccuracyMeters must be positive" }
        require(maxFixAgeMs > 0) { "trackers maxFixAgeMs must be positive" }
        require(pairWindowMs in 1..maxFixAgeMs) { "trackers pairWindowMs must be positive and at most maxFixAgeMs" }
        require(placeSeparationMeters > 0) { "trackers placeSeparationMeters must be positive" }
        require(minPlaces >= 2) { "trackers minPlaces must be at least 2" }
        require(minSpreadMeters >= 0) { "trackers minSpreadMeters must not be negative" }
        require(minFollowMs >= 0) { "trackers minFollowMs must not be negative" }
        require(forgetAfterMs > 0) { "trackers forgetAfterMs must be positive" }
        require(linkGapMs >= 0) { "trackers linkGapMs must not be negative" }
        require(realertAfterMs > 0) { "trackers realertAfterMs must be positive" }
        require(maxTracked > 0) { "trackers maxTracked must be positive" }
    }

    public companion object {
        public const val MIN_SCAN_WINDOW_MS: Long = 5_000
        public const val MIN_FIX_INTERVAL_MS: Long = 10_000
        public const val DEFAULT_SCAN_WINDOW_MS: Long = 25 * 60_000L
        public const val DEFAULT_SAVER_SCAN_WINDOW_MS: Long = 30_000
        public const val DEFAULT_SAVER_SCAN_PAUSE_MS: Long = 150_000
        public const val DEFAULT_REPORT_DELAY_MS: Long = 10_000
        public const val DEFAULT_MIN_RSSI_DBM: Int = -90
        public const val DEFAULT_FIX_INTERVAL_MS: Long = 120_000
        public const val DEFAULT_MAX_FIX_ACCURACY_METERS: Int = 100
        public const val DEFAULT_MAX_FIX_AGE_MS: Long = 300_000
        public const val DEFAULT_PAIR_WINDOW_MS: Long = 60_000
        public const val DEFAULT_PLACE_SEPARATION_METERS: Int = 250
        public const val DEFAULT_MIN_PLACES: Int = 3
        public const val DEFAULT_MIN_SPREAD_METERS: Int = 500
        public const val DEFAULT_MIN_FOLLOW_MS: Long = 30 * 60_000L
        public const val DEFAULT_FORGET_AFTER_MS: Long = 2 * 60 * 60_000L
        public const val DEFAULT_LINK_GAP_MS: Long = 60_000
        public const val DEFAULT_REALERT_AFTER_MS: Long = 6 * 60 * 60_000L
        public const val DEFAULT_MAX_TRACKED: Int = 300
    }
}
