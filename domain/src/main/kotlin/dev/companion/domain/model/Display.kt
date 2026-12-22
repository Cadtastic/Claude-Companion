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
    /** The home screen's buttons, in grid order. Settings is always one of them, so it can never be lost. */
    val homeButtons: List<HomeButton> = DEFAULT_HOME_BUTTONS,
    /** Columns in the home screen's button grid. */
    val homeColumns: Int = DEFAULT_HOME_COLUMNS,
    /** Android's navigation bar (back, home, recents) and the status bar, inside the launcher. */
    val systemBars: SystemBars = SystemBars(),
) {
    init {
        require(homeButtons.isNotEmpty()) { "display homeButtons must not be empty" }
        require(homeButtons.distinct().size == homeButtons.size) { "display homeButtons must not repeat a button" }
        require(HomeButton.SETTINGS in homeButtons) { "display homeButtons must include settings" }
        require(homeColumns in MIN_HOME_COLUMNS..MAX_HOME_COLUMNS) {
            "display homeColumns must be between $MIN_HOME_COLUMNS and $MAX_HOME_COLUMNS"
        }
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
        public const val MIN_HOME_COLUMNS: Int = 1
        public const val MAX_HOME_COLUMNS: Int = 4
        public const val DEFAULT_HOME_COLUMNS: Int = 2
        public val DEFAULT_HOME_BUTTONS: List<HomeButton> =
            listOf(HomeButton.LOOK, HomeButton.NOTE, HomeButton.DUET, HomeButton.DEV, HomeButton.SETTINGS)
    }
}

/** A button on the home screen, named in config by [id]. */
public enum class HomeButton(
    public val id: String,
    /** Does nothing without a Claude API key, so it is hidden until there is one (ADR-0030). */
    public val needsApiKey: Boolean = false,
) {
    LOOK("look", needsApiKey = true),
    NOTE("note"),
    DUET("duet"),
    DEV("dev"),
    DOCK("dock"),
    SETTINGS("settings"),
    ;

    public companion object {
        public fun fromId(id: String): HomeButton? = entries.firstOrNull { it.id == id.trim().lowercase() }
    }
}

/**
 * Which of Android's system bars the launcher hides. A hidden bar comes back
 * for a moment with a swipe in from its edge, then hides again.
 */
public data class SystemBars(
    /** Back, home and recents at the bottom. Hidden by default: the R1 has PTT, the wheel and Back on screen. */
    val hideNavigationBar: Boolean = true,
    /** Clock, battery and notification icons at the top. */
    val hideStatusBar: Boolean = false,
)

/** Equal within rounding: JSON and DataStore round-trips can change the last bits of a float. */
internal fun Float.sameScale(other: Float): Boolean = kotlin.math.abs(this - other) < SCALE_EPSILON

private const val SCALE_EPSILON = 0.001f
