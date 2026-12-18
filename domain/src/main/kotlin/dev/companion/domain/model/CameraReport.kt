package dev.companion.domain.model

/** What a photographed camera most likely is, as judged by Claude (F15, ADR-0021). */
public enum class SurveillanceKind {
    /** Automatic licence plate reader, for example a Flock, Motorola or Genetec unit. */
    ALPR,

    /** Any other surveillance camera (CCTV). */
    CAMERA,

    /** Clearly not a surveillance camera, for example a traffic signal detector or a streetlight. */
    NOT_SURVEILLANCE,

    /** The photo does not show enough to tell. */
    UNSURE,
}

/** How confident Claude is in a [SurveillanceAssessment]. */
public enum class Confidence { LOW, MEDIUM, HIGH }

/** Housing shape, mapped to OpenStreetMap's `camera:type`. */
public enum class CameraHousing { FIXED, DOME, PANNING, UNKNOWN }

/** What the camera is fixed to, mapped to OpenStreetMap's `camera:mount`. */
public enum class CameraMount { POLE, WALL, CEILING, UNKNOWN }

/**
 * Claude's reading of one photo. Every field is either a closed set or a short,
 * cleaned string, because it ends up in a public map note (ADR-0021).
 */
public data class SurveillanceAssessment(
    val kind: SurveillanceKind,
    val confidence: Confidence,
    val housing: CameraHousing = CameraHousing.UNKNOWN,
    val mount: CameraMount = CameraMount.UNKNOWN,
    /** Maker or operator, only when a name or logo is legible in the photo. */
    val brand: String? = null,
    /** One plain sentence on what is visible, for the person to check. */
    val description: String = "",
) {
    init {
        require(brand == null || (brand.isNotBlank() && brand.length <= MAX_BRAND_LENGTH)) { "brand is invalid" }
        require(description.length <= MAX_DESCRIPTION_LENGTH) { "description is too long" }
    }

    /** Whether the photo shows something worth a map note. */
    public val isSurveillance: Boolean get() = kind == SurveillanceKind.ALPR || kind == SurveillanceKind.CAMERA

    public companion object {
        public const val MAX_BRAND_LENGTH: Int = 40
        public const val MAX_DESCRIPTION_LENGTH: Int = 240
    }
}

/** A map note ready to be posted: where it goes and its full, plain text. */
public data class MapNoteDraft(val point: GeoPoint, val text: String) {
    init {
        require(text.isNotBlank()) { "note text must not be blank" }
        require(text.length <= MAX_TEXT_LENGTH) { "note text is too long" }
    }

    public companion object {
        /** OpenStreetMap rejects note comments longer than this. */
        public const val MAX_TEXT_LENGTH: Int = 2000
    }
}

/**
 * A note that was posted; [url] is where anyone can read it. Both are null
 * when the service accepted the note but its answer could not be read.
 */
public data class PostedNote(val id: Long?, val url: String?)

/** An open note already on the map near the report. */
public data class NearbyNote(val id: Long, val point: GeoPoint, val text: String) {
    /** Whether the note seems to be about a surveillance camera too. */
    public val mentionsCamera: Boolean
        get() = CAMERA_WORDS.any { text.contains(it, ignoreCase = true) }

    private companion object {
        val CAMERA_WORDS =
            listOf("surveillance", "camera", "alpr", "anpr", "lpr", "plate reader", "flock", "cctv")
    }
}

/** Why the notes service turned a request down. */
public enum class MapNotesError {
    /** No connection, or a timeout. */
    NETWORK,

    /** Too many notes from this connection; try later. */
    RATE_LIMITED,

    /**
     * Anonymous notes are not accepted here: this address is blocked, or the
     * spot is in a moderation zone that needs a signed-in account.
     */
    BLOCKED,

    /** The service said the note was invalid. */
    REJECTED,

    /** The service is read-only or down for maintenance. */
    UNAVAILABLE,

    /** The answer could not be read, or the configured address is not HTTPS. */
    INVALID_DATA,
}

/** Outcome of a call to the notes service. Never throws for network or service errors. */
public sealed interface MapNotesResult<out T> {
    public data class Ok<T>(val value: T) : MapNotesResult<T>

    public data class Failed(val error: MapNotesError) : MapNotesResult<Nothing>
}

/** Why a photo could not be assessed. */
public sealed interface IdentifyFailure {
    public data class Llm(val error: LlmError) : IdentifyFailure

    public data class Refused(val category: String?) : IdentifyFailure

    /** Claude answered, but not in the expected shape. */
    public data object Unreadable : IdentifyFailure
}

/**
 * Configuration for reporting a camera (docs/configuration.md#report-a-camera).
 * Holds nothing personal: notes are posted anonymously by default.
 */
public data class CameraReportSettings(
    val enabled: Boolean = true,
    /** Mode whose model and effort look at the photo; `null` uses the default mode. */
    val modeId: String? = null,
    /** Base of the OpenStreetMap API 0.6, ending in `/`. Must be HTTPS. Point it at the dev server to try things out. */
    val apiBaseUrl: String = DEFAULT_API_BASE_URL,
    /** Web page for a note; the note's number is appended. */
    val noteWebUrl: String = DEFAULT_NOTE_WEB_URL,
    /** Fixes less accurate than this cannot be posted: the note would land in the wrong place. */
    val maxFixAccuracyMeters: Int = DEFAULT_MAX_FIX_ACCURACY_METERS,
    /** How long to wait for a fix after the photo. */
    val fixTimeoutMs: Long = DEFAULT_FIX_TIMEOUT_MS,
    /** Open notes within this distance are shown before posting, so the same camera is not reported twice. */
    val nearbyRadiusMeters: Int = DEFAULT_NEARBY_RADIUS_METERS,
    val maxTokens: Long = DEFAULT_MAX_TOKENS,
    /** Longest spoken comment. */
    val maxListenMs: Long = DEFAULT_MAX_LISTEN_MS,
    /** How long the "post this?" question waits before going back to the draft. */
    val confirmTimeoutMs: Long = DEFAULT_CONFIRM_TIMEOUT_MS,
    /** Added to every note so mappers know how it was made. Blank leaves it out. */
    val disclosure: String = DEFAULT_DISCLOSURE,
    /** Added as the last line of every note, for example `#surveillance`. Blank leaves it out. */
    val hashtags: String = DEFAULT_HASHTAGS,
) {
    init {
        require(apiBaseUrl.startsWith("https://") && apiBaseUrl.endsWith("/")) {
            "cameraReport apiBaseUrl must be an https URL ending in /"
        }
        require(noteWebUrl.startsWith("https://")) { "cameraReport noteWebUrl must be an https URL" }
        require(maxFixAccuracyMeters in 1..MAX_ACCURACY_LIMIT) {
            "cameraReport maxFixAccuracyMeters must be between 1 and $MAX_ACCURACY_LIMIT"
        }
        require(fixTimeoutMs > 0) { "cameraReport fixTimeoutMs must be positive" }
        require(nearbyRadiusMeters in 1..MAX_NEARBY_RADIUS) {
            "cameraReport nearbyRadiusMeters must be between 1 and $MAX_NEARBY_RADIUS"
        }
        require(maxTokens > 0) { "cameraReport maxTokens must be positive" }
        require(maxListenMs > 0) { "cameraReport maxListenMs must be positive" }
        require(confirmTimeoutMs > 0) { "cameraReport confirmTimeoutMs must be positive" }
        require(disclosure.length <= MAX_FOOTER_LENGTH) { "cameraReport disclosure is too long" }
        require(hashtags.length <= MAX_FOOTER_LENGTH) { "cameraReport hashtags is too long" }
    }

    public companion object {
        public const val DEFAULT_API_BASE_URL: String = "https://api.openstreetmap.org/api/0.6/"
        public const val DEFAULT_NOTE_WEB_URL: String = "https://www.openstreetmap.org/note/"
        public const val DEFAULT_MAX_FIX_ACCURACY_METERS: Int = 25
        public const val DEFAULT_FIX_TIMEOUT_MS: Long = 30_000
        public const val DEFAULT_NEARBY_RADIUS_METERS: Int = 50
        public const val DEFAULT_MAX_TOKENS: Long = 1024
        public const val DEFAULT_MAX_LISTEN_MS: Long = 20_000
        public const val DEFAULT_CONFIRM_TIMEOUT_MS: Long = 30_000
        public const val DEFAULT_DISCLOSURE: String =
            "Seen in person. The photo was checked with an AI assistant, and I read this note before posting it."
        public const val DEFAULT_HASHTAGS: String = "#surveillance"
        private const val MAX_ACCURACY_LIMIT = 200
        private const val MAX_NEARBY_RADIUS = 500
        private const val MAX_FOOTER_LENGTH = 300
    }
}
