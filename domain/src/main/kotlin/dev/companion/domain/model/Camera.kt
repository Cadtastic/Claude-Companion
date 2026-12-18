package dev.companion.domain.model

/** Which camera to open (docs/configuration.md#camera). */
public enum class CameraLens {
    /** Back camera if there is one, else front, else the first camera found. */
    AUTO,
    BACK,
    FRONT,
}

/** Where a motorised camera points. */
public enum class CameraPosition {
    /** Facing out, ready to look. */
    RAISED,

    /** Turned away (on the R1, pointing down) for privacy. */
    STOWED,
}

/**
 * Camera configuration. Rotation is configurable because a rotating camera
 * module can report an orientation that does not match where it points.
 */
public data class CameraSettings(
    val lens: CameraLens = CameraLens.AUTO,
    /** Extra clockwise rotation applied after the sensor's own rotation: 0, 90, 180 or 270. */
    val extraRotationDegrees: Int = 0,
    /** Long edge of the image sent to Claude, in pixels. Larger costs more tokens and upload time. */
    val maxLongEdgePx: Int = DEFAULT_MAX_LONG_EDGE_PX,
    val jpegQuality: Int = DEFAULT_JPEG_QUALITY,
    /** Optional motor control; `null` leaves the camera where it is. */
    val motor: CameraMotorSettings? = null,
) {
    init {
        require(extraRotationDegrees in VALID_ROTATIONS) {
            "extraRotationDegrees must be one of $VALID_ROTATIONS, was $extraRotationDegrees"
        }
        require(maxLongEdgePx in MIN_LONG_EDGE_PX..MAX_LONG_EDGE_PX) {
            "maxLongEdgePx must be in $MIN_LONG_EDGE_PX..$MAX_LONG_EDGE_PX, was $maxLongEdgePx"
        }
        require(jpegQuality in 1..100) { "jpegQuality must be in 1..100, was $jpegQuality" }
    }

    public companion object {
        /** Claude's standard-tier vision limit; larger images are downscaled by the API anyway. */
        public const val DEFAULT_MAX_LONG_EDGE_PX: Int = 1568
        public const val DEFAULT_JPEG_QUALITY: Int = 85
        public const val MIN_LONG_EDGE_PX: Int = 200

        /** Claude's high-resolution tier limit. */
        public const val MAX_LONG_EDGE_PX: Int = 2576
        public val VALID_ROTATIONS: Set<Int> = setOf(0, 90, 180, 270)
    }
}

/**
 * Drives a camera motor by writing a value to a sysfs node. On the R1 this
 * needs a setup that lets the launcher write the node (docs/features.md#f2-look-p0).
 */
public data class CameraMotorSettings(val sysfsPath: String, val raisedValue: String, val stowedValue: String) {
    init {
        // Segment check rather than canonicalisation: sysfs nodes are often symlinks, but ".." must not escape /sys/.
        require(sysfsPath.startsWith("/sys/") && sysfsPath.split('/').none { it == ".." || it == "." }) {
            "motor sysfsPath must be a plain path under /sys/, was '$sysfsPath'"
        }
        require(raisedValue.isNotBlank() && stowedValue.isNotBlank()) { "motor values must not be blank" }
    }

    public fun valueFor(position: CameraPosition): String = when (position) {
        CameraPosition.RAISED -> raisedValue
        CameraPosition.STOWED -> stowedValue
    }
}

/** Why a capture failed, so the UI can show a short message. */
public enum class CameraFailure {
    NO_CAMERA,
    NO_PERMISSION,
    CAPTURE_FAILED,

    /** Inside a place marked sensitive, the camera stays off (F16, ADR-0022). */
    BLOCKED_HERE,

    /** The photo privacy guard could not check the photo, so it was not let out (F16). */
    PRIVACY_GUARD_NOT_READY,
}

public class CameraException(public val failure: CameraFailure, message: String? = null, cause: Throwable? = null) :
    Exception(message ?: failure.name, cause)
