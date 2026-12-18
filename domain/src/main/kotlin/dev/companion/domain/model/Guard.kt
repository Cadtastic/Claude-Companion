package dev.companion.domain.model

/**
 * The security guard's master switch (F12, ADR-0020). It turns every
 * battery-heavy privacy and security feature on or off as one group.
 */
public enum class GuardMode {
    /** Every guarded feature is off. */
    OFF,

    /** Guarded features run wherever you are. */
    ON,

    /** Guarded features run away from home and pause at home. */
    AUTO,
}

/** Whether the device is at home, as far as the home rules can tell. */
public enum class HomePresence {
    HOME,
    AWAY,

    /** No rule has decided yet, for example before the first trusted fix. */
    UNKNOWN,
}

/**
 * A Bluetooth device the user picked as a home signal. The address is how it
 * is matched; the name is only shown. Personal, so [toString] hides both.
 */
public data class BluetoothDeviceRef(val address: String, val name: String) {
    init {
        require(address.isNotBlank()) { "Bluetooth address is required" }
    }

    override fun toString(): String = "BluetoothDeviceRef(redacted)"
}

/**
 * What counts as home for [GuardMode.AUTO]. Any one rule is enough: inside
 * the circle around [place], connected to one of [wifiSsids], or connected
 * to one of [bluetoothDevices]. Personal, so it is stored sealed on the
 * device, never in `config/`, and [toString] hides it.
 */
public data class GuardHome(
    val place: GeoPoint? = null,
    val radiusMeters: Int = GuardSettings.DEFAULT_HOME_RADIUS_METERS,
    val wifiSsids: Set<String> = emptySet(),
    val bluetoothDevices: Set<BluetoothDeviceRef> = emptySet(),
) {
    init {
        require(radiusMeters in GuardSettings.HOME_RADIUS_RANGE) {
            "home radius must be within ${GuardSettings.HOME_RADIUS_RANGE}"
        }
        require(wifiSsids.none { it.isBlank() }) { "home Wi-Fi names must not be blank" }
    }

    /** True when at least one rule is set. */
    val isSet: Boolean get() = place != null || wifiSsids.isNotEmpty() || bluetoothDevices.isNotEmpty()

    /** True when a rule other than the place is set: those can be checked without location fixes. */
    val hasRadioRule: Boolean get() = wifiSsids.isNotEmpty() || bluetoothDevices.isNotEmpty()

    override fun toString(): String = "GuardHome(redacted)"
}

/** Everything the guard keeps on the device: the switch position and the home rules. */
public data class GuardState(val mode: GuardMode = GuardMode.OFF, val home: GuardHome = GuardHome())

/** Why the guard is on or off right now; shown to the user. */
public enum class GuardReason {
    /** `config/guard.json` has `enabled: false`. */
    DISABLED_IN_CONFIG,
    SWITCHED_OFF,
    SWITCHED_ON,

    /** Auto, and the home rules say you are away. */
    AWAY,

    /** Auto with no home rule: treated as away. */
    NO_HOME_SET,

    /** Auto, and no rule has decided yet: on until one does. */
    HOME_UNKNOWN,

    /** Auto, and a home rule matches. */
    AT_HOME,

    /** Paused by the power policy's critical tier (ADR-0019). */
    BATTERY_CRITICAL,

    /** Paused by the power policy's saver tier, when `pauseInSaver` is on. */
    BATTERY_SAVER,
}

/** The guard's effective state: whether guarded features may run, and why. */
public data class GuardStatus(val active: Boolean, val reason: GuardReason)

/** `config/guard.json` (docs/configuration.md#security-guard, ADR-0020). */
public data class GuardSettings(
    /** False removes the guard and every guarded feature, whatever the switch says. */
    val enabled: Boolean = true,
    /** Pause guarded features in the critical power tier. */
    val pauseWhenCritical: Boolean = true,
    /** Also pause them in the saver tier. */
    val pauseInSaver: Boolean = false,
    /** Radius given to a home marked with "Mark here as home". */
    val homeRadiusMeters: Int = DEFAULT_HOME_RADIUS_METERS,
    /** A fix must be this far beyond the radius, after its own error, to count as away. */
    val exitHysteresisMeters: Int = DEFAULT_EXIT_HYSTERESIS_METERS,
    /** Fixes less accurate than this never change home presence. */
    val maxFixAccuracyMeters: Int = DEFAULT_MAX_FIX_ACCURACY_METERS,
    /** How often to check the home place with a low-power fix while auto needs it. */
    val homeCheckIntervalMs: Long = DEFAULT_HOME_CHECK_INTERVAL_MS,
    /** How long home Wi-Fi or Bluetooth must stay gone before it no longer counts as home. */
    val awayGraceMs: Long = DEFAULT_AWAY_GRACE_MS,
    /** Per-feature switches by feature id. A feature missing here is on. */
    val features: Map<String, Boolean> = emptyMap(),
) {
    init {
        require(homeRadiusMeters in HOME_RADIUS_RANGE) { "guard homeRadiusMeters must be within $HOME_RADIUS_RANGE" }
        require(exitHysteresisMeters >= 0) { "guard exitHysteresisMeters must not be negative" }
        require(maxFixAccuracyMeters > 0) { "guard maxFixAccuracyMeters must be positive" }
        require(homeCheckIntervalMs >= MIN_HOME_CHECK_INTERVAL_MS) {
            "guard homeCheckIntervalMs must be at least $MIN_HOME_CHECK_INTERVAL_MS"
        }
        require(awayGraceMs >= 0) { "guard awayGraceMs must not be negative" }
        require(features.keys.none { it.isBlank() }) { "guard feature ids must not be blank" }
    }

    /** Whether the feature with [id] may run when the guard is active. */
    public fun featureEnabled(id: String): Boolean = features[id] ?: true

    public companion object {
        public val HOME_RADIUS_RANGE: IntRange = 50..5_000
        public const val DEFAULT_HOME_RADIUS_METERS: Int = 150
        public const val DEFAULT_EXIT_HYSTERESIS_METERS: Int = 50
        public const val DEFAULT_MAX_FIX_ACCURACY_METERS: Int = 200
        public const val MIN_HOME_CHECK_INTERVAL_MS: Long = 30_000
        public const val DEFAULT_HOME_CHECK_INTERVAL_MS: Long = 300_000
        public const val DEFAULT_AWAY_GRACE_MS: Long = 120_000
    }
}
