package dev.companion.data.config

import kotlinx.serialization.Serializable

/*
 * JSON shapes for one configuration layer (docs/configuration.md). Every field
 * is optional: a layer only states what it overrides. The repo defaults in
 * JSON files in config/ and the on-device overrides use the same shapes.
 */

/** One file's worth of overrides, or the merged on-device override document. */
@Serializable
public data class SettingsLayer(
    val keyMap: KeyMapLayer? = null,
    val modes: ModesLayer? = null,
    val integrations: IntegrationsLayer? = null,
    val history: HistoryLayer? = null,
    val speech: SpeechLayer? = null,
    val camera: CameraLayer? = null,
    val look: LookLayer? = null,
    val dock: DockLayer? = null,
    val gestures: GesturesLayer? = null,
    val capture: CaptureLayer? = null,
    val devPager: DevPagerLayer? = null,
    val network: NetworkLayer? = null,
    val reminders: ReminderLayer? = null,
    val tools: ToolsLayer? = null,
    val power: PowerLayer? = null,
    val guard: GuardLayer? = null,
    val cameraReport: CameraReportLayer? = null,
    val roomCheck: RoomCheckLayer? = null,
    val trackers: TrackersLayer? = null,
    val alpr: AlprLayer? = null,
    val panic: PanicLayer? = null,
    val privacy: PrivacyLayer? = null,
    val display: DisplayLayer? = null,
)

/** `config/keymap.json`. A key code of [KeyMapLayer.UNMAPPED] or an empty string means "not mapped". */
@Serializable
public data class KeyMapLayer(
    val ptt: KeyBinding? = null,
    val wheelUp: KeyBinding? = null,
    val wheelDown: KeyBinding? = null,
    val wheelPress: KeyBinding? = null,
    val doublePressWindowMs: Long? = null,
    val longPressMs: Long? = null,
) {
    public companion object {
        public const val UNMAPPED: String = "KEYCODE_TBD"
    }
}

@Serializable
public data class KeyBinding(val keyCode: String)

/** `config/modes.json`. A layer that lists [modes] replaces the whole list. */
@Serializable
public data class ModesLayer(val defaultMode: String? = null, val modes: List<ModeConfig>? = null)

@Serializable
public data class ModeConfig(
    val id: String,
    val name: String,
    val model: String,
    val systemPrompt: String = "",
    val speak: Boolean = true,
    /** One of `low`, `medium`, `high`, `xhigh`, `max`; omitted uses the model default. */
    val effort: String? = null,
    val maxTokens: Long? = null,
    /** Ask the API to retry a refused request on a fallback model. Set false for models without fallback support. */
    val refusalFallback: Boolean = true,
)

/** `config/integrations.json`. An empty [proxyBaseUrl] means "call the Claude API directly". */
@Serializable
public data class IntegrationsLayer(
    val duetBrowserPackage: String? = null,
    val duetUrl: String? = null,
    val duetNotificationOrigin: String? = null,
    val proxyBaseUrl: String? = null,
    /** `panel` (a Custom Tab over the launcher) or `browser`. */
    val duetOpenAs: String? = null,
)

/** `config/history.json`. Omitted fields keep the built-in defaults in [dev.companion.domain.model.HistorySettings]. */
@Serializable
public data class HistoryLayer(
    val persist: Boolean? = null,
    val retentionDays: Int? = null,
    val maxMessagesPerConversation: Int? = null,
    val storeImages: Boolean? = null,
)

/**
 * `config/speech.json` (docs/configuration.md#speech). [sttEngine] is `vosk` or
 * `none`; an empty [ttsEngine] means the system default text-to-speech engine.
 */
@Serializable
public data class SpeechLayer(
    val sttEngine: String? = null,
    val modelUrl: String? = null,
    val modelSha256: String? = null,
    val maxListenMs: Long? = null,
    val ttsEngine: String? = null,
    val ttsRate: Float? = null,
)

/**
 * `config/camera.json`. [lens] is `auto`, `back` or `front`. A [motor] with an
 * empty [CameraMotorLayer.sysfsPath] turns motor control off.
 */
@Serializable
public data class CameraLayer(
    val lens: String? = null,
    val extraRotationDegrees: Int? = null,
    val maxLongEdgePx: Int? = null,
    val jpegQuality: Int? = null,
    val motor: CameraMotorLayer? = null,
)

@Serializable
public data class CameraMotorLayer(
    val sysfsPath: String? = null,
    val raisedValue: String? = null,
    val stowedValue: String? = null,
)

/** `config/look.json`. A layer that lists [prompts] replaces the whole list; an empty [modeId] means the default mode. */
@Serializable
public data class LookLayer(val modeId: String? = null, val prompts: List<LookPromptConfig>? = null)

/** `config/gestures.json` (docs/configuration.md#gestures). Omitted fields keep the built-in defaults. */
@Serializable
public data class GesturesLayer(
    val faceDownQuiet: Boolean? = null,
    val silenceNotifications: Boolean? = null,
    val pickUpShowsHome: Boolean? = null,
    val samplingPeriodMs: Long? = null,
    val maxReportLatencyMs: Long? = null,
    val settleMs: Long? = null,
    val faceDownToleranceDegrees: Int? = null,
    val pickUpTiltDegrees: Int? = null,
    val pickUpShakeMs2: Float? = null,
    val pickUpMinRestMs: Long? = null,
    val pickUpConfirmMs: Long? = null,
    val pauseInBatterySaver: Boolean? = null,
)

@Serializable
public data class LookPromptConfig(val id: String, val label: String, val question: String)

/**
 * `config/dock.json` (docs/configuration.md#dock). [clock] is `system`, `12h`
 * or `24h`. Nested sections override field by field.
 */
@Serializable
public data class DockLayer(
    val activateOnCharge: Boolean? = null,
    val exitOnUnplug: Boolean? = null,
    val clock: String? = null,
    val calendar: DockCalendarLayer? = null,
    val brief: DockBriefLayer? = null,
    val dimming: DockDimmingLayer? = null,
)

/** [source] is `none`, `ics` or `caldav`. The URL and credentials are entered on the device, never here. */
@Serializable
public data class DockCalendarLayer(
    val source: String? = null,
    val lookaheadHours: Int? = null,
    val refreshMinutes: Int? = null,
    val maxEvents: Int? = null,
)

/** An empty [modeId] means the default mode. */
@Serializable
public data class DockBriefLayer(
    val enabled: Boolean? = null,
    val modeId: String? = null,
    val prompt: String? = null,
    val refreshMinutes: Int? = null,
    val maxTokens: Long? = null,
    val shareEventDetails: Boolean? = null,
    val shareDuetDetails: Boolean? = null,
)

/** Night hours are `HH:mm`; empty [nightStart] and [nightEnd] turn night dimming off. */
@Serializable
public data class DockDimmingLayer(
    val keepScreenOn: Boolean? = null,
    val dimAfterSeconds: Int? = null,
    val dimBrightness: Float? = null,
    val nightStart: String? = null,
    val nightEnd: String? = null,
    val nightBrightness: Float? = null,
)

/**
 * `config/capture.json` (docs/configuration.md#voice-capture). [sinks] are
 * `local`, `webhook` or `email`; a layer that lists them replaces the whole
 * list. An empty [modeId] means the default mode. Destinations (URLs, tokens,
 * addresses) are never part of a layer: they are entered on the device.
 */
@Serializable
public data class CaptureLayer(
    val modeId: String? = null,
    val instructions: String? = null,
    val sinks: List<String>? = null,
    val localMaxCaptures: Int? = null,
    val includeTranscript: Boolean? = null,
    val maxTokens: Long? = null,
    val maxListenMs: Long? = null,
)

/**
 * `config/devpager.json` (docs/configuration.md#dev-pager). A layer that lists
 * [repos] or [sessionBranchPrefixes] replaces the whole list. The access token
 * is never part of a layer: it is entered on the device.
 */
@Serializable
public data class DevPagerLayer(
    val apiBaseUrl: String? = null,
    val apiVersion: String? = null,
    /** `owner/name` entries. */
    val repos: List<String>? = null,
    val maxPullRequestsPerRepo: Int? = null,
    val includeDrafts: Boolean? = null,
    val sessionBranchPrefixes: List<String>? = null,
    val refreshMinutes: Int? = null,
    val ask: DevAskLayer? = null,
)

/** An empty [modeId] means the default mode. */
@Serializable
public data class DevAskLayer(
    val modeId: String? = null,
    val prompt: String? = null,
    val maxTokens: Long? = null,
    val includeLogTail: Boolean? = null,
    val logTailLines: Int? = null,
    val defaultQuestion: String? = null,
    val maxListenMs: Long? = null,
)

/**
 * `config/network.json` (docs/configuration.md#network). [dataSaver] is
 * `auto`, `always` or `never`. Nested sections override field by field.
 */
@Serializable
public data class NetworkLayer(
    val dataSaver: String? = null,
    val requireValidated: Boolean? = null,
    val saver: NetworkSaverLayer? = null,
    val outbox: NetworkOutboxLayer? = null,
)

/** An empty [modeId] keeps the default mode while saving data. */
@Serializable
public data class NetworkSaverLayer(
    val maxLongEdgePx: Int? = null,
    val jpegQuality: Int? = null,
    val modeId: String? = null,
    val downloadSpeechModel: Boolean? = null,
)

@Serializable
public data class NetworkOutboxLayer(
    val queueQuestions: Boolean? = null,
    val queueLook: Boolean? = null,
    val retryCaptures: Boolean? = null,
    val maxItems: Int? = null,
    val maxPhotos: Int? = null,
    val maxAgeHours: Int? = null,
    val maxAttempts: Int? = null,
    val retryDelayMs: Long? = null,
    val maxRetryDelayMs: Long? = null,
)

/**
 * `config/reminders.json` (docs/configuration.md#location-reminders). An empty
 * [modeId] means the default mode. Places are never part of a layer: they are
 * saved by voice on the device.
 */
@Serializable
public data class ReminderLayer(
    val enabled: Boolean? = null,
    val modeId: String? = null,
    val defaultRadiusMeters: Int? = null,
    val exitHysteresisMeters: Int? = null,
    val maxFixAccuracyMeters: Int? = null,
    val minIntervalMs: Long? = null,
    val maxIntervalMs: Long? = null,
    val travelSpeedKmh: Int? = null,
    val lowBatteryPercent: Int? = null,
    val lowBatteryIntervalFactor: Int? = null,
    val maxPlaces: Int? = null,
    val maxReminders: Int? = null,
    val speak: Boolean? = null,
    val fixTimeoutMs: Long? = null,
    val maxTokens: Long? = null,
    val maxListenMs: Long? = null,
    val pauseWhenStill: Boolean? = null,
    val stillAfterMs: Long? = null,
    val stillRadiusMeters: Int? = null,
)

/**
 * Policy for your own tools (F10), from
 * `config/tools.json` (docs/configuration.md#your-tools). Only policy lives
 * here: servers, URLs and tokens are entered on the device (ADR-0016).
 */
@Serializable
public data class ToolsLayer(
    val enabled: Boolean? = null,
    val maxRoundsPerAnswer: Int? = null,
    val confirmTimeoutSeconds: Int? = null,
    val maxResultChars: Int? = null,
    val listCacheMinutes: Int? = null,
    val trustReadOnlyHints: Boolean? = null,
    val speakConfirmations: Boolean? = null,
    /** Added to the system prompt when tools are offered; `null` keeps the built-in text, empty adds nothing. */
    val instructions: String? = null,
)

/** `config/power.json` (docs/configuration.md#power, ADR-0019). */
@Serializable
public data class PowerLayer(
    val saverBelowPercent: Int? = null,
    val criticalBelowPercent: Int? = null,
    val followSystemSaver: Boolean? = null,
    val pauseRemindersWhenCritical: Boolean? = null,
)

/** `config/guard.json` (docs/configuration.md#security-guard, ADR-0020). Home rules are kept on the device. */
@Serializable
public data class GuardLayer(
    val enabled: Boolean? = null,
    val pauseWhenCritical: Boolean? = null,
    val pauseInSaver: Boolean? = null,
    val homeRadiusMeters: Int? = null,
    val exitHysteresisMeters: Int? = null,
    val maxFixAccuracyMeters: Int? = null,
    val homeCheckIntervalMs: Long? = null,
    val awayGraceMs: Long? = null,
    /** Per-feature switches; a later layer overrides one feature at a time. */
    val features: Map<String, Boolean>? = null,
)

/**
 * `config/camerareport.json` (docs/configuration.md#report-a-camera, ADR-0021).
 * An empty [modeId] means the default mode. A `null` [disclosure] or
 * [hashtags] keeps the built-in text; an empty one leaves it out.
 */
@Serializable
public data class CameraReportLayer(
    val enabled: Boolean? = null,
    val modeId: String? = null,
    val apiBaseUrl: String? = null,
    val noteWebUrl: String? = null,
    val maxFixAccuracyMeters: Int? = null,
    val fixTimeoutMs: Long? = null,
    val nearbyRadiusMeters: Int? = null,
    val maxTokens: Long? = null,
    val maxListenMs: Long? = null,
    val confirmTimeoutMs: Long? = null,
    val disclosure: String? = null,
    val hashtags: String? = null,
)

/**
 * `config/roomcheck.json` (docs/configuration.md#room-check, ADR-0024). The
 * lists ([vendors], [namePatterns], [videoServiceTypes]) replace the lower
 * layer's list as a whole.
 */
@Serializable
public data class RoomCheckLayer(
    val listenMs: Long? = null,
    val wifiScanTimeoutMs: Long? = null,
    val sendDiscoveryQueries: Boolean? = null,
    val explainWithClaude: Boolean? = null,
    val shareNamesWithClaude: Boolean? = null,
    val modeId: String? = null,
    val maxTokens: Long? = null,
    /** `null` keeps the built-in prompt. */
    val prompt: String? = null,
    val nearSignalDbm: Int? = null,
    val vendors: List<CameraVendorLayer>? = null,
    val namePatterns: List<NamePatternLayer>? = null,
    val videoServiceTypes: List<String>? = null,
)

/** A camera or camera-chip maker. [confidence] is `strong` (makes cameras) or `weak` (also makes other things). */
@Serializable
public data class CameraVendorLayer(
    val name: String,
    val confidence: String = "strong",
    val ouis: List<String> = emptyList(),
)

/** A case-insensitive regular expression matched against network and device names. */
@Serializable
public data class NamePatternLayer(val label: String, val regex: String, val confidence: String = "weak")

/**
 * `config/trackers.json` (docs/configuration.md#unknown-trackers, ADR-0026).
 * [kinds] replaces the lower layer's list as a whole; names are `find_my`,
 * `find_hub`, `smarttag`, `tile` and `dult`. [scanPower] is `low_power` or
 * `balanced`.
 */
@Serializable
public data class TrackersLayer(
    val kinds: List<String>? = null,
    val includeNearOwner: Boolean? = null,
    val scanPower: String? = null,
    val scanWindowMs: Long? = null,
    val scanPauseMs: Long? = null,
    val saverScanWindowMs: Long? = null,
    val saverScanPauseMs: Long? = null,
    val reportDelayMs: Long? = null,
    val minRssiDbm: Int? = null,
    val fixIntervalMs: Long? = null,
    val maxFixAccuracyMeters: Int? = null,
    val maxFixAgeMs: Long? = null,
    val pairWindowMs: Long? = null,
    val placeSeparationMeters: Int? = null,
    val minPlaces: Int? = null,
    val minSpreadMeters: Int? = null,
    val minFollowMs: Long? = null,
    val forgetAfterMs: Long? = null,
    val linkGapMs: Long? = null,
    val realertAfterMs: Long? = null,
    val maxTracked: Int? = null,
)

/**
 * `config/alpr.json` (docs/configuration.md#plate-reader-alerts, ADR-0027).
 * [manufacturers] replaces the lower layer's list as a whole; [units] is
 * `metric` or `imperial`.
 */
@Serializable
public data class AlprLayer(
    val enabled: Boolean? = null,
    val overpassUrl: String? = null,
    val areaRadiusMeters: Int? = null,
    val areaGridMeters: Int? = null,
    val edgeMarginMeters: Int? = null,
    val refreshAfterMs: Long? = null,
    val retryAfterMs: Long? = null,
    val refreshWhenSavingData: Boolean? = null,
    val alertDistanceMeters: Int? = null,
    val facingToleranceDegrees: Int? = null,
    val aheadToleranceDegrees: Int? = null,
    val alertWhenDirectionUnknown: Boolean? = null,
    val minHeadingMoveMeters: Int? = null,
    val headingStaleMs: Long? = null,
    val maxFixAccuracyMeters: Int? = null,
    val manufacturers: List<String>? = null,
    val speak: Boolean? = null,
    val notify: Boolean? = null,
    val units: String? = null,
    val minIntervalMs: Long? = null,
    val maxIntervalMs: Long? = null,
    val travelSpeedKmh: Int? = null,
    val saverIntervalFactor: Int? = null,
    val maxCameras: Int? = null,
)

/** `config/privacy.json` (docs/configuration.md#privacy-guard, ADR-0022). Places are marked on the device only. */
@Serializable
public data class PrivacyLayer(
    val redactPhotos: Boolean? = null,
    /** Any of "face" and "plate". */
    val redact: List<String>? = null,
    /** "fill" or "pixelate". */
    val style: String? = null,
    val marginPercent: Int? = null,
    val faceMinScore: Float? = null,
    val plateMinScore: Float? = null,
    val plateTiles: Boolean? = null,
    /** Replaces the whole built-in face model entry when set. */
    val faceModel: DetectorModelLayer? = null,
    val plateModel: DetectorModelLayer? = null,
    val sensitivePlaces: Boolean? = null,
    /** Any of "camera" and "microphone". */
    val blockInSensitivePlaces: List<String>? = null,
    /** "allow" or "block". */
    val whenLocationUnknown: String? = null,
    val maxFixAgeMs: Long? = null,
    val fixTimeoutMs: Long? = null,
    val maxFixAccuracyMeters: Int? = null,
)

@Serializable
public data class DetectorModelLayer(val url: String, val sha256: String)

/**
 * `config/display.json` (docs/configuration.md#display). A layer that lists [textScaleSteps] or
 * [homeButtons] replaces that list; [systemBars] fields override one by one.
 */
@Serializable
public data class DisplayLayer(
    val textScale: Float? = null,
    val textScaleSteps: List<Float>? = null,
    val homeButtons: List<String>? = null,
    val homeColumns: Int? = null,
    val systemBars: SystemBarsLayer? = null,
)

@Serializable
public data class SystemBarsLayer(val hideNavigationBar: Boolean? = null, val hideStatusBar: Boolean? = null)
