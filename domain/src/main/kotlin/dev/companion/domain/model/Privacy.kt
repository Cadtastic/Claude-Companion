package dev.companion.domain.model

/** What the photo privacy guard covers before a photo leaves the device (F16, ADR-0022). */
public enum class RegionKind {
    FACE,
    PLATE,
}

/** How a sensitive region is hidden. */
public enum class RedactionStyle {
    /** A solid box. Nothing of the region survives; the default. */
    FILL,

    /**
     * Coarse blocks of the region's average colours. Keeps the scene easier
     * to read for Claude, but very coarse mosaics of text can sometimes be
     * reversed, so plates are always filled.
     */
    PIXELATE,
}

/** A sensor the guard can switch off inside a sensitive place. */
public enum class GuardedSense {
    CAMERA,
    MICROPHONE,
}

/** What to do when a guarded sense is used and the device cannot tell where it is. */
public enum class UnknownLocationPolicy {
    /** Allow the capture; photos are still redacted. */
    ALLOW,

    /** Refuse the capture, in case the device is inside a sensitive place. */
    BLOCK,
}

/**
 * An on-device detection model, downloaded on first use and pinned by hash:
 * a file whose SHA-256 differs is rejected, so a swapped download never runs.
 */
public data class DetectorModel(val url: String, val sha256: String) {
    init {
        require(url.startsWith("https://")) { "detector model url must be an https URL" }
        require(SHA256_HEX.matches(sha256)) { "detector model sha256 must be 64 lowercase hex characters" }
    }

    private companion object {
        val SHA256_HEX = Regex("[0-9a-f]{64}")
    }
}

/** Photo privacy guard configuration (docs/configuration.md#privacy-guard, ADR-0022). */
public data class PrivacyGuardSettings(
    /** Detect and hide [redact] regions in every photo before it is sent, queued or saved. */
    val redactPhotos: Boolean = true,
    val redact: Set<RegionKind> = RegionKind.entries.toSet(),
    val style: RedactionStyle = RedactionStyle.FILL,
    /** Grow each detected box by this share of its size on every side, so hair and plate frames are covered. */
    val marginPercent: Int = DEFAULT_MARGIN_PERCENT,
    /** Lowest detector score that counts as a face; lower hides more, including some false alarms. */
    val faceMinScore: Float = DEFAULT_FACE_MIN_SCORE,
    val plateMinScore: Float = DEFAULT_PLATE_MIN_SCORE,
    /**
     * Also look for plates in each quarter of the photo. The plate model
     * works on a small input, so distant plates are only found this way; it
     * costs four extra detector runs per photo.
     */
    val plateTiles: Boolean = true,
    val faceModel: DetectorModel = DEFAULT_FACE_MODEL,
    val plateModel: DetectorModel = DEFAULT_PLATE_MODEL,
    /** Switch off [blockInSensitivePlaces] inside saved places marked sensitive. */
    val sensitivePlaces: Boolean = true,
    val blockInSensitivePlaces: Set<GuardedSense> = setOf(GuardedSense.CAMERA),
    val whenLocationUnknown: UnknownLocationPolicy = UnknownLocationPolicy.ALLOW,
    /**
     * A fix this recent is reused instead of asking for a new one. Its
     * uncertainty grows with its age, as if the user had walked away from it.
     */
    val maxFixAgeMs: Long = DEFAULT_MAX_FIX_AGE_MS,
    /** How long to wait for a fix before treating the location as unknown. */
    val fixTimeoutMs: Long = DEFAULT_FIX_TIMEOUT_MS,
    /** Fixes less accurate than this count as an unknown location. */
    val maxFixAccuracyMeters: Int = DEFAULT_MAX_FIX_ACCURACY_METERS,
) {
    init {
        require(marginPercent in 0..MAX_MARGIN_PERCENT) { "marginPercent must be between 0 and $MAX_MARGIN_PERCENT" }
        require(faceMinScore in SCORE_RANGE) { "faceMinScore must be between 0.05 and 0.99" }
        require(plateMinScore in SCORE_RANGE) { "plateMinScore must be between 0.05 and 0.99" }
        require(maxFixAgeMs >= 0) { "maxFixAgeMs must not be negative" }
        require(fixTimeoutMs in 1..MAX_FIX_TIMEOUT_MS) { "fixTimeoutMs must be between 1 and $MAX_FIX_TIMEOUT_MS" }
        require(maxFixAccuracyMeters in 10..5_000) { "maxFixAccuracyMeters must be between 10 and 5000" }
    }

    public companion object {
        public const val DEFAULT_MARGIN_PERCENT: Int = 15
        public const val MAX_MARGIN_PERCENT: Int = 100
        public const val DEFAULT_FACE_MIN_SCORE: Float = 0.6f
        public const val DEFAULT_PLATE_MIN_SCORE: Float = 0.6f
        public val SCORE_RANGE: ClosedFloatingPointRange<Float> = 0.05f..0.99f
        public const val DEFAULT_MAX_FIX_AGE_MS: Long = 30_000
        public const val DEFAULT_FIX_TIMEOUT_MS: Long = 8_000
        public const val MAX_FIX_TIMEOUT_MS: Long = 60_000

        /** How fast a reused fix's uncertainty grows: a brisk walk, in metres per second. */
        public const val STALE_FIX_GROWTH_MPS: Double = 2.0
        public const val DEFAULT_MAX_FIX_ACCURACY_METERS: Int = 200

        private const val ZOO: String =
            "https://media.githubusercontent.com/media/opencv/opencv_zoo/48b10fa505aeb51fbd127fc60a5c660040e823b7"

        /** YuNet face detector from the OpenCV model zoo (MIT licence), 2023mar release, pinned to a zoo commit. */
        public val DEFAULT_FACE_MODEL: DetectorModel =
            DetectorModel(
                url =
                ZOO + "/models/" +
                    "face_detection_yunet/face_detection_yunet_2023mar.onnx",
                sha256 = "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4",
            )

        /** LPD-YuNet plate detector from the OpenCV model zoo (Apache 2.0), 2023mar release, pinned to a zoo commit. */
        public val DEFAULT_PLATE_MODEL: DetectorModel =
            DetectorModel(
                url =
                ZOO + "/models/" +
                    "license_plate_detection_yunet/license_plate_detection_lpd_yunet_2023mar.onnx",
                sha256 = "6d4978a7b6d25514d5e24811b82bfb511d166bdd8ca3b03aa63c1623d4d039c7",
            )
    }
}

/**
 * A decoded photo: [pixels] holds `width * height` ARGB colours, row by row.
 * Kept in memory only, never written anywhere.
 */
public class PixelImage(public val width: Int, public val height: Int, public val pixels: IntArray) {
    init {
        require(width > 0 && height > 0) { "image must not be empty" }
        require(pixels.size == width * height) { "pixel count must be width * height" }
    }

    public fun pixel(x: Int, y: Int): Int = pixels[y * width + x]

    override fun toString(): String = "PixelImage(${width}x$height)"
}

/** An axis-aligned box in image pixels; [right] and [bottom] are exclusive. */
public data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width: Float get() = right - left
    val height: Float get() = bottom - top
    val area: Float get() = if (right > left && bottom > top) width * height else 0f

    /** Intersection over union, 0 when the boxes do not overlap. */
    public fun iou(other: Box): Float {
        val overlap =
            Box(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
                .area
        val union = area + other.area - overlap
        return if (union <= 0f) 0f else overlap / union
    }
}

/** Something the detector found that must not leave the device. */
public data class SensitiveRegion(val kind: RegionKind, val box: Box, val score: Float)

/** Whether the guard's detection models are ready to use. */
public sealed interface GuardModelState {
    /** Photo redaction is off, so no model is needed. */
    public data object NotRequired : GuardModelState

    public data object Missing : GuardModelState

    public data class Downloading(val percent: Int?) : GuardModelState

    public data object Ready : GuardModelState

    /** The last download or load failed; the next photo tries again. */
    public data class Failed(val detail: String) : GuardModelState
}

/** Why a photo was not let out. */
public enum class GuardFailure {
    /** The detection models are not installed yet, or failed to load. */
    NOT_READY,

    /** The photo could not be read or redacted. */
    REDACTION_FAILED,
}

/** Thrown instead of returning a photo that could not be checked: the guard fails closed. */
public class PrivacyGuardException(
    public val failure: GuardFailure,
    message: String? = null,
    cause: Throwable? = null,
) : Exception(message ?: failure.name, cause)

/** The sensitive-place check's answer for one capture. */
public sealed interface PlaceVerdict {
    public data object Allowed : PlaceVerdict

    /** Inside [placeName], or the location is unknown and the policy is to block ([placeName] null). */
    public data class Blocked(val placeName: String?) : PlaceVerdict
}
