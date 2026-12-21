package dev.companion.domain.model

/**
 * `config/display.json` (docs/configuration.md#display). The launcher's text
 * size is its own setting: it ignores Android's font size, so a small system
 * density on the R1 can still get readable text, and changing one never moves
 * the other.
 */
public data class DisplaySettings(
    /** Text size used until the person picks one on the device; must be one of [textScaleSteps]. */
    val textScale: Float = DEFAULT_TEXT_SCALE,
    /** The sizes the on-device setting steps through, smallest first. 1.0 is Material's own size. */
    val textScaleSteps: List<Float> = DEFAULT_TEXT_SCALE_STEPS,
) {
    init {
        require(textScaleSteps.isNotEmpty()) { "display textScaleSteps must not be empty" }
        require(textScaleSteps.all { it in MIN_TEXT_SCALE..MAX_TEXT_SCALE }) {
            "display textScaleSteps must be between $MIN_TEXT_SCALE and $MAX_TEXT_SCALE"
        }
        require(textScaleSteps.zipWithNext().all { (a, b) -> a < b }) {
            "display textScaleSteps must be strictly increasing"
        }
        require(textScaleSteps.any { it.sameScale(textScale) }) {
            "display textScale $textScale must be one of textScaleSteps"
        }
    }

    public companion object {
        public const val MIN_TEXT_SCALE: Float = 0.5f
        public const val MAX_TEXT_SCALE: Float = 3.0f
        public const val DEFAULT_TEXT_SCALE: Float = 1.3f
        public val DEFAULT_TEXT_SCALE_STEPS: List<Float> = listOf(1.0f, 1.15f, 1.3f, 1.5f, 1.75f, 2.0f)
    }
}

/** Equal within rounding: JSON and DataStore round-trips can change the last bits of a float. */
internal fun Float.sameScale(other: Float): Boolean = kotlin.math.abs(this - other) < SCALE_EPSILON

private const val SCALE_EPSILON = 0.001f
