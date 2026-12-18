package dev.companion.domain.model

/** Physical controls the launcher understands. Device adapters map raw key codes to these. */
public enum class Button { PTT, WHEEL_UP, WHEEL_DOWN, WHEEL_PRESS }

/** A raw press or release of a [Button], timestamped in milliseconds on a monotonic clock. */
public data class ButtonInput(val button: Button, val action: Action, val timestampMs: Long) {
    public enum class Action { DOWN, UP }
}

/** Normalised hardware events that features react to (ARD §4). */
public sealed interface HardwareEvent {
    public data object PttDown : HardwareEvent

    public data object PttUp : HardwareEvent

    /** PTT held for at least [KeyMap.longPressMs]. Emitted while the button is still down. */
    public data object PttLongPress : HardwareEvent

    /** Second PTT press within [KeyMap.doublePressWindowMs] of the previous release. Emitted after its PttDown. */
    public data object DoublePtt : HardwareEvent

    public data object WheelUp : HardwareEvent

    public data object WheelDown : HardwareEvent

    public data object WheelPress : HardwareEvent
}

/**
 * Maps Android key code names (for example `KEYCODE_VOLUME_UP`) to [Button]s, plus gesture timing.
 * A `null` key code means "not mapped yet" (docs/configuration.md#hardware-key-map).
 */
public data class KeyMap(
    val bindings: Map<Button, String?>,
    val doublePressWindowMs: Long = DEFAULT_DOUBLE_PRESS_WINDOW_MS,
    val longPressMs: Long = DEFAULT_LONG_PRESS_MS,
) {
    init {
        require(doublePressWindowMs > 0) { "doublePressWindowMs must be positive" }
        require(longPressMs > 0) { "longPressMs must be positive" }
        val mapped = bindings.values.filterNotNull()
        require(mapped.toSet().size == mapped.size) { "a key code can only be bound to one button" }
    }

    public fun keyCodeFor(button: Button): String? = bindings[button]

    /**
     * Reverse lookup used by device adapters. A key may be configured by any of
     * its [names] (for example `KEYCODE_VOLUME_UP` or its number `24`).
     */
    public fun buttonFor(vararg names: String): Button? =
        bindings.entries.firstOrNull { (_, keyCode) -> keyCode != null && keyCode in names }?.key

    public companion object {
        public const val DEFAULT_DOUBLE_PRESS_WINDOW_MS: Long = 350
        public const val DEFAULT_LONG_PRESS_MS: Long = 500
    }
}

/** Device posture from the motion sensor (F4). */
public enum class Posture { FACE_DOWN, PICKED_UP, STILL }
