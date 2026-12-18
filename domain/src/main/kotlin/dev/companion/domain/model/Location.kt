package dev.companion.domain.model

/** A position on Earth in WGS 84 degrees. Never leaves the device (ADR-0017). */
public data class GeoPoint(val latitude: Double, val longitude: Double) {
    init {
        require(latitude in -90.0..90.0) { "latitude must be between -90 and 90" }
        require(longitude in -180.0..180.0) { "longitude must be between -180 and 180" }
    }

    /** Hides the coordinates, so a stray log line never records where the user is. */
    override fun toString(): String = "GeoPoint(redacted)"
}

/** One position reading from the device's location providers. */
public data class LocationFix(
    val point: GeoPoint,
    /** Radius of 68% confidence, in metres. */
    val accuracyMeters: Float,
    /** When the fix was taken, in wall-clock milliseconds. */
    val timeMillis: Long,
) {
    init {
        require(accuracyMeters >= 0f) { "accuracy must not be negative" }
    }
}

/** How hard the location providers should work for a fix; lower is kinder to the battery. */
public enum class FixQuality {
    /** Satellite fixes; used near a geofence edge. */
    HIGH,

    /** Whatever the device has that is cheaper than continuous satellite fixes. */
    BALANCED,

    /** Coarse and rare; used when every place is far away. */
    LOW_POWER,
}

/** What the geofence watcher asks the location providers for. */
public data class FixRequest(
    val intervalMs: Long,
    /** Fixes closer than this to the previous one are not delivered. */
    val minDistanceMeters: Float,
    val quality: FixQuality,
) {
    init {
        require(intervalMs > 0) { "intervalMs must be positive" }
        require(minDistanceMeters >= 0f) { "minDistanceMeters must not be negative" }
    }
}

/** Whether location can be used right now. */
public enum class LocationStatus {
    READY,

    /** The user has not granted location access to the launcher. */
    NO_PERMISSION,

    /** Location is switched off in system settings. */
    DISABLED,

    /** The device has no usable location provider. */
    NO_PROVIDER,
}

/** A named place the user saved by voice, with the circle that counts as being there. */
public data class Place(
    val id: String,
    val name: String,
    val center: GeoPoint,
    val radiusMeters: Int,
    /**
     * Made for a single "when I leave here" reminder rather than saved by
     * name; removed automatically once it has no reminders left.
     */
    val transient: Boolean = false,
) {
    init {
        require(id.isNotBlank()) { "place id must not be blank" }
        require(name.isNotBlank()) { "place name must not be blank" }
        require(name.length <= MAX_NAME_LENGTH) { "place name is too long" }
        require(radiusMeters in ReminderSettings.RADIUS_RANGE) {
            "place radius must be within ${ReminderSettings.RADIUS_RANGE}"
        }
    }

    public companion object {
        public const val MAX_NAME_LENGTH: Int = 60
    }
}

/** Whether a reminder fires on the way in or on the way out. */
public enum class ReminderTrigger {
    ARRIVE,
    LEAVE,
}

/** "When I get to <place>, remind me to <text>". Fires once, then is removed. */
public data class LocationReminder(
    val id: String,
    val placeId: String,
    val text: String,
    val trigger: ReminderTrigger,
    val createdAtMillis: Long,
) {
    init {
        require(id.isNotBlank()) { "reminder id must not be blank" }
        require(text.isNotBlank()) { "reminder text must not be blank" }
        require(text.length <= MAX_TEXT_LENGTH) { "reminder text is too long" }
    }

    public companion object {
        public const val MAX_TEXT_LENGTH: Int = 500
    }
}

/** Where the device was, relative to one place, at the last trusted fix. */
public enum class Presence {
    INSIDE,
    OUTSIDE,

    /** No trusted fix since the place started being watched; a first fix never fires a reminder. */
    UNKNOWN,
}

/**
 * Configuration for location reminders (docs/configuration.md#location-reminders).
 * Holds no places: those are personal and live only on the device.
 */
public data class ReminderSettings(
    /** Off stops the watcher and hides the voice flow's location use. */
    val enabled: Boolean = true,
    /** Mode whose model and effort read spoken requests; `null` uses the default mode. */
    val modeId: String? = null,
    /** Radius of a newly saved place. */
    val defaultRadiusMeters: Int = DEFAULT_RADIUS_METERS,
    /** Leaving counts only this far beyond the radius, so GPS jitter at the edge doesn't flap. */
    val exitHysteresisMeters: Int = DEFAULT_EXIT_HYSTERESIS_METERS,
    /** Fixes less accurate than this are ignored. */
    val maxFixAccuracyMeters: Int = DEFAULT_MAX_FIX_ACCURACY_METERS,
    /** Shortest time between fixes, used when a place is close. */
    val minIntervalMs: Long = DEFAULT_MIN_INTERVAL_MS,
    /** Longest time between fixes, used when every place is far away. */
    val maxIntervalMs: Long = DEFAULT_MAX_INTERVAL_MS,
    /** Fastest the user is assumed to travel; sets how soon a far place could be reached. */
    val travelSpeedKmh: Int = DEFAULT_TRAVEL_SPEED_KMH,
    /** At or below this battery level, and not charging, fixes are rarer and never satellite-only. */
    val lowBatteryPercent: Int = DEFAULT_LOW_BATTERY_PERCENT,
    /** How much longer the interval gets on low battery. */
    val lowBatteryIntervalFactor: Int = DEFAULT_LOW_BATTERY_FACTOR,
    val maxPlaces: Int = DEFAULT_MAX_PLACES,
    val maxReminders: Int = DEFAULT_MAX_REMINDERS,
    /** Also read a firing reminder aloud, unless the device is face down. */
    val speak: Boolean = true,
    /** How long to wait for a fix when saving the current place. */
    val fixTimeoutMs: Long = DEFAULT_FIX_TIMEOUT_MS,
    val maxTokens: Long = DEFAULT_MAX_TOKENS,
    val maxListenMs: Long = DEFAULT_MAX_LISTEN_MS,
    /** Stop asking for fixes once the device stays put, and resume when it moves (ADR-0019). Needs a motion sensor. */
    val pauseWhenStill: Boolean = true,
    /** How long fixes must stay within [stillRadiusMeters] before the watcher pauses. */
    val stillAfterMs: Long = DEFAULT_STILL_AFTER_MS,
    /** How far fixes may wander, on top of their accuracy, and still count as staying put. */
    val stillRadiusMeters: Int = DEFAULT_STILL_RADIUS_METERS,
) {
    init {
        require(defaultRadiusMeters in RADIUS_RANGE) { "defaultRadiusMeters must be within $RADIUS_RANGE" }
        require(exitHysteresisMeters in 0..1_000) { "exitHysteresisMeters must be between 0 and 1000" }
        require(maxFixAccuracyMeters in 10..5_000) { "maxFixAccuracyMeters must be between 10 and 5000" }
        require(minIntervalMs >= MIN_INTERVAL_FLOOR_MS) { "minIntervalMs must be at least $MIN_INTERVAL_FLOOR_MS" }
        require(maxIntervalMs >= minIntervalMs) { "maxIntervalMs must not be below minIntervalMs" }
        require(travelSpeedKmh in 5..300) { "travelSpeedKmh must be between 5 and 300" }
        require(lowBatteryPercent in 0..100) { "lowBatteryPercent must be between 0 and 100" }
        require(lowBatteryIntervalFactor in 1..10) { "lowBatteryIntervalFactor must be between 1 and 10" }
        require(maxPlaces in 1..MAX_PLACES_LIMIT) { "maxPlaces must be between 1 and $MAX_PLACES_LIMIT" }
        require(maxReminders in 1..MAX_REMINDERS_LIMIT) { "maxReminders must be between 1 and $MAX_REMINDERS_LIMIT" }
        require(fixTimeoutMs > 0) { "fixTimeoutMs must be positive" }
        require(maxTokens > 0) { "reminders maxTokens must be positive" }
        require(maxListenMs > 0) { "reminders maxListenMs must be positive" }
        require(stillAfterMs >= MIN_STILL_AFTER_MS) { "stillAfterMs must be at least $MIN_STILL_AFTER_MS" }
        require(stillRadiusMeters in STILL_RADIUS_RANGE) { "stillRadiusMeters must be within $STILL_RADIUS_RANGE" }
    }

    public companion object {
        public val RADIUS_RANGE: IntRange = 50..5_000
        public const val DEFAULT_RADIUS_METERS: Int = 150
        public const val DEFAULT_EXIT_HYSTERESIS_METERS: Int = 50
        public const val DEFAULT_MAX_FIX_ACCURACY_METERS: Int = 200
        public const val MIN_INTERVAL_FLOOR_MS: Long = 10_000
        public const val DEFAULT_MIN_INTERVAL_MS: Long = 30_000
        public const val DEFAULT_MAX_INTERVAL_MS: Long = 900_000
        public const val DEFAULT_TRAVEL_SPEED_KMH: Int = 100
        public const val DEFAULT_LOW_BATTERY_PERCENT: Int = 20
        public const val DEFAULT_LOW_BATTERY_FACTOR: Int = 3
        public const val DEFAULT_MAX_PLACES: Int = 20
        public const val DEFAULT_MAX_REMINDERS: Int = 50
        public const val MAX_PLACES_LIMIT: Int = 200
        public const val MAX_REMINDERS_LIMIT: Int = 500
        public const val DEFAULT_FIX_TIMEOUT_MS: Long = 60_000
        public const val DEFAULT_MAX_TOKENS: Long = 1_024
        public const val DEFAULT_MAX_LISTEN_MS: Long = 30_000
        public const val DEFAULT_STILL_AFTER_MS: Long = 300_000
        public const val MIN_STILL_AFTER_MS: Long = 60_000
        public const val DEFAULT_STILL_RADIUS_METERS: Int = 100
        public val STILL_RADIUS_RANGE: IntRange = 10..1_000
    }
}

/** What Claude made of a spoken reminder request (F11). Place names are the user's words, never coordinates. */
public sealed interface ReminderCommand {
    /** "When I get to the office, remind me to call Sam." [placeName] is null when the speaker said "here". */
    public data class Remind(val placeName: String?, val text: String, val trigger: ReminderTrigger) : ReminderCommand

    /** "Remember this place as the gym." Saves the current position under [name]. */
    public data class SavePlace(val name: String) : ReminderCommand

    /** "Forget the gym." Removes the place and its reminders. */
    public data class ForgetPlace(val name: String) : ReminderCommand

    /** "Cancel my reminders for the office", or every reminder when [placeName] is null. */
    public data class Cancel(val placeName: String?) : ReminderCommand

    /** The request was not about location reminders, or too vague to act on. */
    public data object Unclear : ReminderCommand
}

/** Why a spoken request could not be read. */
public sealed interface InterpretFailure {
    public data class Llm(val error: LlmError) : InterpretFailure

    public data class Refused(val category: String?) : InterpretFailure

    /** Claude answered, but not in the expected shape. */
    public data object Unreadable : InterpretFailure
}

/** The result of one spoken reminder request, for the screen and for speech. */
public sealed interface ReminderOutcome {
    public data class ReminderSet(val reminder: LocationReminder, val place: Place) : ReminderOutcome

    /** [replaced] is true when a place with the same name was moved to the current position. */
    public data class PlaceSaved(val place: Place, val replaced: Boolean) : ReminderOutcome

    public data class PlaceForgotten(val name: String, val remindersRemoved: Int) : ReminderOutcome

    public data class Cancelled(val placeName: String?, val count: Int) : ReminderOutcome

    /** The named place has not been saved. [known] lists the saved names. */
    public data class UnknownPlace(val name: String, val known: List<String>) : ReminderOutcome

    /** Saving would pass `maxPlaces` or `maxReminders`. */
    public data class LimitReached(val limit: Int, val places: Boolean) : ReminderOutcome

    public data class LocationUnavailable(val status: LocationStatus) : ReminderOutcome

    /** No fix accurate enough arrived in time. */
    public data object NoFix : ReminderOutcome

    /** Location reminders are switched off in config. */
    public data object Disabled : ReminderOutcome

    public data object NotUnderstood : ReminderOutcome

    /** The encrypted store could not be written; nothing was changed. */
    public data object NotSaved : ReminderOutcome

    public data class NotRead(val reason: InterpretFailure) : ReminderOutcome

    public data object NothingHeard : ReminderOutcome

    public data class Speech(val error: SpeechError) : ReminderOutcome
}

public enum class ReminderPhase {
    IDLE,

    /** PTT is held and speech is being captured. */
    LISTENING,

    /** Claude is reading the request, or a fix is being taken. */
    WORKING,

    /** Finished; [ReminderVoiceState.outcome] says what happened. */
    DONE,
}

/** What the spoken reminder flow is doing, for the reminders screen. */
public data class ReminderVoiceState(
    val phase: ReminderPhase = ReminderPhase.IDLE,
    val transcript: String = "",
    val outcome: ReminderOutcome? = null,
)
