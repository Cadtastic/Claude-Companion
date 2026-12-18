package dev.companion.domain.model

/** How the device reaches the internet right now (F7, ADR-0018). */
public enum class Transport {
    /** No usable network. */
    NONE,
    WIFI,
    CELLULAR,
    ETHERNET,

    /** Bluetooth tethering, VPN-only or anything else. */
    OTHER,
}

/**
 * A snapshot of the default network, as the platform reports it. Policy
 * (what counts as online, when to save data) lives in
 * [dev.companion.domain.network.NetworkPolicy], not here.
 */
public data class Connectivity(
    val transport: Transport,
    /** The network claims internet access. */
    val hasInternet: Boolean = transport != Transport.NONE,
    /** The platform's connectivity check reached the internet (false behind a captive portal). */
    val validated: Boolean = hasInternet,
    /** Data on this network is billed or capped (mobile data, a metered hotspot). */
    val metered: Boolean = transport == Transport.CELLULAR,
    /** Mobile data from a network other than the SIM's home network. */
    val roaming: Boolean = false,
    /** The user turned on Android's system-wide Data Saver. */
    val systemDataSaver: Boolean = false,
) {
    public companion object {
        public val OFFLINE: Connectivity = Connectivity(Transport.NONE)
        public val WIFI: Connectivity = Connectivity(Transport.WIFI)
        public val CELLULAR: Connectivity = Connectivity(Transport.CELLULAR)
    }
}

/** When the data saver applies (docs/configuration.md#network). */
public enum class DataSaverMode {
    /** On metered networks, while roaming, or when Android's Data Saver is on. */
    AUTO,

    /** Always, even on Wi-Fi. */
    ALWAYS,

    /** Never. */
    NEVER,
}

/** What changes while the data saver is on. */
public data class SaverSettings(
    /** Long edge of photos sent to Claude. Smaller than [CameraSettings.maxLongEdgePx] to save upload data. */
    val maxLongEdgePx: Int = DEFAULT_MAX_LONG_EDGE_PX,
    val jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    /** Mode that replaces the default mode while saving data; `null` keeps the default mode. */
    val modeId: String? = null,
    /** Allow the large speech model download on a metered network. */
    val downloadSpeechModel: Boolean = false,
) {
    init {
        require(maxLongEdgePx in CameraSettings.MIN_LONG_EDGE_PX..CameraSettings.MAX_LONG_EDGE_PX) {
            "saver maxLongEdgePx must be in ${CameraSettings.MIN_LONG_EDGE_PX}..${CameraSettings.MAX_LONG_EDGE_PX}"
        }
        require(jpegQuality in 1..100) { "saver jpegQuality must be in 1..100" }
    }

    public companion object {
        public const val DEFAULT_MAX_LONG_EDGE_PX: Int = 1024
        public const val DEFAULT_JPEG_QUALITY: Int = 75
    }
}

/** The offline queue (docs/configuration.md#network). */
public data class OutboxSettings(
    /** Queue walkie-talkie questions asked while offline and answer them once back online. */
    val queueQuestions: Boolean = true,
    /** Queue Look photos and their question while offline. Photos are kept encrypted until sent. */
    val queueLook: Boolean = true,
    /** Retry webhook delivery and organising of voice captures that failed for lack of a connection. */
    val retryCaptures: Boolean = true,
    /** Most entries kept; a new entry beyond this is refused rather than dropping an older one. */
    val maxItems: Int = DEFAULT_MAX_ITEMS,
    /** Most queued photos, since each one is large. */
    val maxPhotos: Int = DEFAULT_MAX_PHOTOS,
    /** Entries older than this are dropped unsent. */
    val maxAgeHours: Int = DEFAULT_MAX_AGE_HOURS,
    /**
     * Failed sends of one entry before it is dropped. Lost connections and a
     * missing or rejected API key don't count: those entries wait until they
     * expire instead, since the user can fix them.
     */
    val maxAttempts: Int = DEFAULT_MAX_ATTEMPTS,
    /** First wait before retrying after a failed send; doubles each time up to [maxRetryDelayMs]. */
    val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
    val maxRetryDelayMs: Long = DEFAULT_MAX_RETRY_DELAY_MS,
) {
    init {
        require(maxItems in 1..MAX_ITEMS) { "outbox maxItems must be in 1..$MAX_ITEMS" }
        require(maxPhotos in 0..maxItems) { "outbox maxPhotos must be in 0..maxItems" }
        require(maxAgeHours > 0) { "outbox maxAgeHours must be positive" }
        require(maxAttempts > 0) { "outbox maxAttempts must be positive" }
        require(retryDelayMs > 0) { "outbox retryDelayMs must be positive" }
        require(maxRetryDelayMs >= retryDelayMs) { "outbox maxRetryDelayMs must be at least retryDelayMs" }
    }

    public val maxAgeMillis: Long get() = maxAgeHours * 3_600_000L

    public companion object {
        public const val DEFAULT_MAX_ITEMS: Int = 30
        public const val MAX_ITEMS: Int = 500
        public const val DEFAULT_MAX_PHOTOS: Int = 5
        public const val DEFAULT_MAX_AGE_HOURS: Int = 48
        public const val DEFAULT_MAX_ATTEMPTS: Int = 8
        public const val DEFAULT_RETRY_DELAY_MS: Long = 15_000
        public const val DEFAULT_MAX_RETRY_DELAY_MS: Long = 15 * 60_000
    }
}

/** Network behaviour away from Wi-Fi (F7, docs/configuration.md#network). */
public data class NetworkSettings(
    val dataSaver: DataSaverMode = DataSaverMode.AUTO,
    val saver: SaverSettings = SaverSettings(),
    val outbox: OutboxSettings = OutboxSettings(),
    /**
     * Treat a network as online only once Android's connectivity check
     * passed. Turn off if the OS has that check disabled and the launcher
     * shows "offline" on a working network.
     */
    val requireValidated: Boolean = true,
)

/** What the header shows: the connection, whether data is being saved, and how much is waiting. */
public data class NetworkStatus(
    val connectivity: Connectivity,
    val online: Boolean,
    val dataSaver: Boolean,
    /** Entries waiting in the offline queue. */
    val queued: Int,
)
