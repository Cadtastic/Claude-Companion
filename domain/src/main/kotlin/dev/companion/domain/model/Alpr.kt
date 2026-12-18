package dev.companion.domain.model

/**
 * A licence plate reader (ALPR) mapped in OpenStreetMap as
 * `man_made=surveillance` + `surveillance:type=ALPR` (F13, ADR-0027).
 * Public map data, so [toString] shows it as is.
 */
public data class AlprCamera(
    /** The OSM element, for example `node/123`. */
    val id: String,
    val point: GeoPoint,
    /**
     * Directions the camera looks, in degrees clockwise from north, from the
     * OSM `direction` (or `camera:direction`) tag. Empty when not mapped.
     */
    val facing: List<Double> = emptyList(),
    val manufacturer: String? = null,
    val operator: String? = null,
) {
    init {
        require(id.isNotBlank()) { "camera id must not be blank" }
        require(facing.all { it >= 0.0 && it < 360.0 }) { "camera directions must be within [0, 360)" }
    }
}

/**
 * The cameras downloaded for one circle of map, kept offline until it is
 * stale or you travel near its edge. [center] is snapped to a grid, so it
 * says only roughly where you were.
 */
public data class AlprArea(
    val center: GeoPoint,
    val radiusMeters: Int,
    val fetchedAtMillis: Long,
    val cameras: List<AlprCamera>,
) {
    init {
        require(radiusMeters > 0) { "area radius must be positive" }
    }

    override fun toString(): String = "AlprArea(cameras=${cameras.size}, fetchedAtMillis=$fetchedAtMillis)"
}

/** One warning: the nearest camera to warn about, and how many more qualify right now. */
public data class AlprAlert(
    val camera: AlprCamera,
    val distanceMeters: Double,
    /** True when the camera's direction is mapped and it faces you. */
    val facingYou: Boolean,
    /** Cameras in this warning, [camera] included. */
    val count: Int = 1,
) {
    init {
        require(count >= 1) { "an alert covers at least one camera" }
    }
}

/** Why the map could not be downloaded. */
public enum class AlprMapError {
    NETWORK,

    /** The server is busy or rate limiting (Overpass answers 429 or 504 when overloaded). */
    BUSY,

    /** The server refused the query. */
    REJECTED,

    /** The answer was not a usable Overpass JSON document, or was too large. */
    INVALID_DATA,
}

public sealed interface AlprMapResult {
    public data class Ok(val cameras: List<AlprCamera>) : AlprMapResult

    public data class Failed(val error: AlprMapError) : AlprMapResult
}

/** Units used when a warning is spoken. */
public enum class DistanceUnits {
    METRIC,
    IMPERIAL,
}

/** `config/alpr.json` (docs/configuration.md#plate-reader-alerts, ADR-0027). */
public data class AlprSettings(
    /** Off removes the feature from the guard. The guard's `features.alpr` switch also turns it off. */
    val enabled: Boolean = true,
    /** Overpass API interpreter endpoint. HTTPS only. */
    val overpassUrl: String = DEFAULT_OVERPASS_URL,
    /** Radius of map downloaded around you. */
    val areaRadiusMeters: Int = DEFAULT_AREA_RADIUS_METERS,
    /** The download's center is snapped to a grid this coarse, so the server never sees your exact spot. */
    val areaGridMeters: Int = DEFAULT_AREA_GRID_METERS,
    /** Download a new area once you are this close to the edge of the cached one. */
    val edgeMarginMeters: Int = DEFAULT_EDGE_MARGIN_METERS,
    /** A cached area older than this is refreshed when the network allows. */
    val refreshAfterMs: Long = DEFAULT_REFRESH_AFTER_MS,
    /** After a failed download, wait this long before trying again. */
    val retryAfterMs: Long = DEFAULT_RETRY_AFTER_MS,
    /**
     * Refresh a stale area while the data saver is on (ADR-0018). A missing
     * area is always downloaded when online: it is small, and without it
     * there are no warnings.
     */
    val refreshWhenSavingData: Boolean = false,
    /** Warn when a camera is this close. */
    val alertDistanceMeters: Int = DEFAULT_ALERT_DISTANCE_METERS,
    /** A camera counts as facing you when its direction is within this many degrees of the line to you. */
    val facingToleranceDegrees: Int = DEFAULT_FACING_TOLERANCE_DEGREES,
    /** A camera counts as ahead when it is within this many degrees of your direction of travel. */
    val aheadToleranceDegrees: Int = DEFAULT_AHEAD_TOLERANCE_DEGREES,
    /** Also warn about cameras whose direction is not mapped. */
    val alertWhenDirectionUnknown: Boolean = true,
    /** You must move this far between fixes before a direction of travel is worked out. */
    val minHeadingMoveMeters: Int = DEFAULT_MIN_HEADING_MOVE_METERS,
    /** A direction of travel older than this is forgotten (you stopped). */
    val headingStaleMs: Long = DEFAULT_HEADING_STALE_MS,
    /** Fixes less accurate than this are ignored. */
    val maxFixAccuracyMeters: Int = DEFAULT_MAX_FIX_ACCURACY_METERS,
    /** Only warn about these manufacturers (case-insensitive, part of the name). Empty means every camera. */
    val manufacturers: List<String> = emptyList(),
    /** Read warnings aloud (silent while the device is face down). */
    val speak: Boolean = true,
    /** Also show warnings as a notification. */
    val notify: Boolean = true,
    val units: DistanceUnits = DistanceUnits.IMPERIAL,
    /** Shortest time between fixes, used when a camera is close. */
    val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    /** Longest time between fixes, used when every camera is far away. */
    val maxIntervalMs: Long = DEFAULT_MAX_INTERVAL_MS,
    /** Fastest you are assumed to travel; sets how soon a far camera could be reached. */
    val travelSpeedKmh: Int = DEFAULT_TRAVEL_SPEED_KMH,
    /** How much longer the interval gets in the power saver tier (ADR-0019). */
    val saverIntervalFactor: Int = DEFAULT_SAVER_INTERVAL_FACTOR,
    /** Cameras beyond this many in one area are dropped (furthest first), to bound memory. */
    val maxCameras: Int = DEFAULT_MAX_CAMERAS,
) {
    init {
        require(overpassUrl.startsWith("https://")) { "alpr overpassUrl must be an https URL" }
        require(areaRadiusMeters in AREA_RADIUS_RANGE) { "alpr areaRadiusMeters must be within $AREA_RADIUS_RANGE" }
        require(areaGridMeters in 0..areaRadiusMeters / 2) {
            "alpr areaGridMeters must be between 0 and half of areaRadiusMeters"
        }
        require(edgeMarginMeters in 0 until areaRadiusMeters - areaGridMeters) {
            "alpr edgeMarginMeters must be below areaRadiusMeters minus areaGridMeters"
        }
        require(refreshAfterMs >= MIN_REFRESH_AFTER_MS) { "alpr refreshAfterMs must be at least $MIN_REFRESH_AFTER_MS" }
        require(retryAfterMs >= MIN_RETRY_AFTER_MS) { "alpr retryAfterMs must be at least $MIN_RETRY_AFTER_MS" }
        require(alertDistanceMeters in ALERT_DISTANCE_RANGE) {
            "alpr alertDistanceMeters must be within $ALERT_DISTANCE_RANGE"
        }
        require(facingToleranceDegrees in 0..180) { "alpr facingToleranceDegrees must be between 0 and 180" }
        require(aheadToleranceDegrees in 0..180) { "alpr aheadToleranceDegrees must be between 0 and 180" }
        require(minHeadingMoveMeters in 1..500) { "alpr minHeadingMoveMeters must be between 1 and 500" }
        require(headingStaleMs > 0) { "alpr headingStaleMs must be positive" }
        require(maxFixAccuracyMeters in 5..1_000) { "alpr maxFixAccuracyMeters must be between 5 and 1000" }
        require(manufacturers.none { it.isBlank() }) { "alpr manufacturers must not be blank" }
        require(minIntervalMs >= MIN_INTERVAL_FLOOR_MS) { "alpr minIntervalMs must be at least $MIN_INTERVAL_FLOOR_MS" }
        require(maxIntervalMs >= minIntervalMs) { "alpr maxIntervalMs must not be below minIntervalMs" }
        require(travelSpeedKmh in 5..300) { "alpr travelSpeedKmh must be between 5 and 300" }
        require(saverIntervalFactor in 1..10) { "alpr saverIntervalFactor must be between 1 and 10" }
        require(maxCameras in 1..MAX_CAMERAS_LIMIT) { "alpr maxCameras must be between 1 and $MAX_CAMERAS_LIMIT" }
    }

    /** True when [camera] passes the [manufacturers] filter. */
    public fun includes(camera: AlprCamera): Boolean = manufacturers.isEmpty() ||
        camera.manufacturer?.let { name -> manufacturers.any { name.contains(it, ignoreCase = true) } } == true

    public companion object {
        public const val FEATURE_ID: String = "alpr"
        public const val DEFAULT_OVERPASS_URL: String = "https://overpass-api.de/api/interpreter"
        public val AREA_RADIUS_RANGE: IntRange = 2_000..100_000
        public const val DEFAULT_AREA_RADIUS_METERS: Int = 25_000
        public const val DEFAULT_AREA_GRID_METERS: Int = 5_000
        public const val DEFAULT_EDGE_MARGIN_METERS: Int = 5_000
        public const val DEFAULT_REFRESH_AFTER_MS: Long = 7 * 24 * 60 * 60 * 1_000L
        public const val MIN_REFRESH_AFTER_MS: Long = 60 * 60 * 1_000L
        public const val DEFAULT_RETRY_AFTER_MS: Long = 30 * 60 * 1_000L
        public const val MIN_RETRY_AFTER_MS: Long = 60 * 1_000L
        public val ALERT_DISTANCE_RANGE: IntRange = 50..3_000
        public const val DEFAULT_ALERT_DISTANCE_METERS: Int = 400
        public const val DEFAULT_FACING_TOLERANCE_DEGREES: Int = 60
        public const val DEFAULT_AHEAD_TOLERANCE_DEGREES: Int = 60
        public const val DEFAULT_MIN_HEADING_MOVE_METERS: Int = 20
        public const val DEFAULT_HEADING_STALE_MS: Long = 60_000
        public const val DEFAULT_MAX_FIX_ACCURACY_METERS: Int = 50
        public const val MIN_INTERVAL_FLOOR_MS: Long = 1_000
        public const val DEFAULT_MIN_INTERVAL_MS: Long = 3_000
        public const val DEFAULT_MAX_INTERVAL_MS: Long = 120_000
        public const val DEFAULT_TRAVEL_SPEED_KMH: Int = 110
        public const val DEFAULT_SAVER_INTERVAL_FACTOR: Int = 2
        public const val DEFAULT_MAX_CAMERAS: Int = 5_000
        public const val MAX_CAMERAS_LIMIT: Int = 50_000
    }
}
