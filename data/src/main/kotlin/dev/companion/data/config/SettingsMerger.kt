package dev.companion.data.config

import dev.companion.domain.model.Button
import dev.companion.domain.model.CameraLens
import dev.companion.domain.model.CameraMotorSettings
import dev.companion.domain.model.CameraSettings
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.Effort
import dev.companion.domain.model.GestureSettings
import dev.companion.domain.model.HistorySettings
import dev.companion.domain.model.Integrations
import dev.companion.domain.model.KeyMap
import dev.companion.domain.model.LookPrompt
import dev.companion.domain.model.LookSettings
import dev.companion.domain.model.Mode
import dev.companion.domain.model.SinkType
import dev.companion.domain.model.SpeechSettings
import dev.companion.domain.model.SttEngine
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * Merges configuration layers in order; later layers win
 * (docs/configuration.md#layers). Scalars override field by field; a mode list
 * replaces the previous list as a whole so forkers get exactly the modes they
 * wrote.
 */
public object SettingsMerger {
    internal val json: Json =
        Json {
            ignoreUnknownKeys = true
            isLenient = false
        }

    /** Parses one layer. Blank input is an empty layer. */
    public fun parse(text: String?): SettingsLayer {
        if (text.isNullOrBlank()) return SettingsLayer()
        return try {
            json.decodeFromString(SettingsLayer.serializer(), text)
        } catch (e: SerializationException) {
            throw ConfigException("Invalid settings JSON: ${e.message}", e)
        } catch (e: IllegalArgumentException) {
            throw ConfigException("Invalid settings JSON: ${e.message}", e)
        }
    }

    /** Serialises a layer, for storing on-device overrides. */
    public fun encode(layer: SettingsLayer): String = json.encodeToString(SettingsLayer.serializer(), layer)

    public fun merge(layers: List<SettingsLayer>): CompanionSettings {
        val merged = layers.fold(SettingsLayer(), ::overlay)
        return try {
            merged.toSettings()
        } catch (e: IllegalArgumentException) {
            throw ConfigException("Invalid configuration: ${e.message}", e)
        }
    }

    private fun overlay(base: SettingsLayer, top: SettingsLayer): SettingsLayer = SettingsLayer(
        keyMap = overlayKeyMap(base.keyMap, top.keyMap),
        modes = overlayModes(base.modes, top.modes),
        integrations = overlayIntegrations(base.integrations, top.integrations),
        history = overlayHistory(base.history, top.history),
        speech = overlaySpeech(base.speech, top.speech),
        camera = overlayCamera(base.camera, top.camera),
        look = overlayLook(base.look, top.look),
        gestures = overlayGestures(base.gestures, top.gestures),
        capture = overlayCapture(base.capture, top.capture),
    )

    private fun overlayGestures(base: GesturesLayer?, top: GesturesLayer?): GesturesLayer? {
        if (base == null || top == null) return top ?: base
        return GesturesLayer(
            faceDownQuiet = top.faceDownQuiet ?: base.faceDownQuiet,
            silenceNotifications = top.silenceNotifications ?: base.silenceNotifications,
            pickUpShowsHome = top.pickUpShowsHome ?: base.pickUpShowsHome,
            samplingPeriodMs = top.samplingPeriodMs ?: base.samplingPeriodMs,
            maxReportLatencyMs = top.maxReportLatencyMs ?: base.maxReportLatencyMs,
            settleMs = top.settleMs ?: base.settleMs,
            faceDownToleranceDegrees = top.faceDownToleranceDegrees ?: base.faceDownToleranceDegrees,
            pickUpTiltDegrees = top.pickUpTiltDegrees ?: base.pickUpTiltDegrees,
            pickUpShakeMs2 = top.pickUpShakeMs2 ?: base.pickUpShakeMs2,
            pickUpMinRestMs = top.pickUpMinRestMs ?: base.pickUpMinRestMs,
            pickUpConfirmMs = top.pickUpConfirmMs ?: base.pickUpConfirmMs,
            pauseInBatterySaver = top.pauseInBatterySaver ?: base.pauseInBatterySaver,
        )
    }

    private fun overlaySpeech(base: SpeechLayer?, top: SpeechLayer?): SpeechLayer? {
        if (base == null || top == null) return top ?: base
        return SpeechLayer(
            sttEngine = top.sttEngine ?: base.sttEngine,
            modelUrl = top.modelUrl ?: base.modelUrl,
            modelSha256 = top.modelSha256 ?: base.modelSha256,
            maxListenMs = top.maxListenMs ?: base.maxListenMs,
            ttsEngine = top.ttsEngine ?: base.ttsEngine,
            ttsRate = top.ttsRate ?: base.ttsRate,
        )
    }

    private fun overlayKeyMap(base: KeyMapLayer?, top: KeyMapLayer?): KeyMapLayer? {
        if (base == null || top == null) return top ?: base
        return KeyMapLayer(
            ptt = top.ptt ?: base.ptt,
            wheelUp = top.wheelUp ?: base.wheelUp,
            wheelDown = top.wheelDown ?: base.wheelDown,
            wheelPress = top.wheelPress ?: base.wheelPress,
            doublePressWindowMs = top.doublePressWindowMs ?: base.doublePressWindowMs,
            longPressMs = top.longPressMs ?: base.longPressMs,
        )
    }

    private fun overlayModes(base: ModesLayer?, top: ModesLayer?): ModesLayer? {
        if (base == null || top == null) return top ?: base
        return ModesLayer(
            defaultMode = top.defaultMode ?: base.defaultMode,
            modes = top.modes ?: base.modes,
        )
    }

    private fun overlayIntegrations(base: IntegrationsLayer?, top: IntegrationsLayer?): IntegrationsLayer? {
        if (base == null || top == null) return top ?: base
        return IntegrationsLayer(
            duetBrowserPackage = top.duetBrowserPackage ?: base.duetBrowserPackage,
            duetUrl = top.duetUrl ?: base.duetUrl,
            duetNotificationOrigin = top.duetNotificationOrigin ?: base.duetNotificationOrigin,
            proxyBaseUrl = top.proxyBaseUrl ?: base.proxyBaseUrl,
        )
    }

    private fun overlayHistory(base: HistoryLayer?, top: HistoryLayer?): HistoryLayer? {
        if (base == null || top == null) return top ?: base
        return HistoryLayer(
            persist = top.persist ?: base.persist,
            retentionDays = top.retentionDays ?: base.retentionDays,
            maxMessagesPerConversation = top.maxMessagesPerConversation ?: base.maxMessagesPerConversation,
            storeImages = top.storeImages ?: base.storeImages,
        )
    }

    private fun overlayCamera(base: CameraLayer?, top: CameraLayer?): CameraLayer? {
        if (base == null || top == null) return top ?: base
        return CameraLayer(
            lens = top.lens ?: base.lens,
            extraRotationDegrees = top.extraRotationDegrees ?: base.extraRotationDegrees,
            maxLongEdgePx = top.maxLongEdgePx ?: base.maxLongEdgePx,
            jpegQuality = top.jpegQuality ?: base.jpegQuality,
            motor = overlayMotor(base.motor, top.motor),
        )
    }

    private fun overlayMotor(base: CameraMotorLayer?, top: CameraMotorLayer?): CameraMotorLayer? {
        if (base == null || top == null) return top ?: base
        return CameraMotorLayer(
            sysfsPath = top.sysfsPath ?: base.sysfsPath,
            raisedValue = top.raisedValue ?: base.raisedValue,
            stowedValue = top.stowedValue ?: base.stowedValue,
        )
    }

    private fun overlayLook(base: LookLayer?, top: LookLayer?): LookLayer? {
        if (base == null || top == null) return top ?: base
        return LookLayer(modeId = top.modeId ?: base.modeId, prompts = top.prompts ?: base.prompts)
    }

    private fun overlayCapture(base: CaptureLayer?, top: CaptureLayer?): CaptureLayer? {
        if (base == null || top == null) return top ?: base
        return CaptureLayer(
            modeId = top.modeId ?: base.modeId,
            instructions = top.instructions ?: base.instructions,
            sinks = top.sinks ?: base.sinks,
            localMaxCaptures = top.localMaxCaptures ?: base.localMaxCaptures,
            includeTranscript = top.includeTranscript ?: base.includeTranscript,
            maxTokens = top.maxTokens ?: base.maxTokens,
            maxListenMs = top.maxListenMs ?: base.maxListenMs,
        )
    }

    private fun SettingsLayer.toSettings(): CompanionSettings {
        val keyMapLayer = keyMap ?: KeyMapLayer()
        val modeConfigs = modes?.modes.orEmpty()
        require(modeConfigs.isNotEmpty()) { "no modes are configured" }
        val integrationsLayer = integrations ?: IntegrationsLayer()
        return CompanionSettings(
            keyMap =
            KeyMap(
                bindings =
                mapOf(
                    Button.PTT to keyMapLayer.ptt.keyCodeOrNull(),
                    Button.WHEEL_UP to keyMapLayer.wheelUp.keyCodeOrNull(),
                    Button.WHEEL_DOWN to keyMapLayer.wheelDown.keyCodeOrNull(),
                    Button.WHEEL_PRESS to keyMapLayer.wheelPress.keyCodeOrNull(),
                ),
                doublePressWindowMs = keyMapLayer.doublePressWindowMs ?: KeyMap.DEFAULT_DOUBLE_PRESS_WINDOW_MS,
                longPressMs = keyMapLayer.longPressMs ?: KeyMap.DEFAULT_LONG_PRESS_MS,
            ),
            modes = modeConfigs.map { it.toMode() },
            defaultModeId = modes?.defaultMode ?: modeConfigs.first().id,
            integrations =
            Integrations(
                duetBrowserPackage = integrationsLayer.duetBrowserPackage.orEmpty(),
                duetUrl = integrationsLayer.duetUrl.orEmpty(),
                duetNotificationOrigin = integrationsLayer.duetNotificationOrigin.orEmpty(),
                proxyBaseUrl = integrationsLayer.proxyBaseUrl?.takeIf { it.isNotBlank() },
            ),
            history = (history ?: HistoryLayer()).toHistorySettings(),
            speech = (speech ?: SpeechLayer()).toSpeechSettings(),
            camera = (camera ?: CameraLayer()).toCameraSettings(),
            look = (look ?: LookLayer()).toLookSettings(),
            gestures = (gestures ?: GesturesLayer()).toGestureSettings(),
            capture = (capture ?: CaptureLayer()).toCaptureSettings(),
        )
    }

    private fun GesturesLayer.toGestureSettings(): GestureSettings {
        val defaults = GestureSettings()
        return GestureSettings(
            faceDownQuiet = faceDownQuiet ?: defaults.faceDownQuiet,
            silenceNotifications = silenceNotifications ?: defaults.silenceNotifications,
            pickUpShowsHome = pickUpShowsHome ?: defaults.pickUpShowsHome,
            samplingPeriodMs = samplingPeriodMs ?: defaults.samplingPeriodMs,
            maxReportLatencyMs = maxReportLatencyMs ?: defaults.maxReportLatencyMs,
            settleMs = settleMs ?: defaults.settleMs,
            faceDownToleranceDegrees = faceDownToleranceDegrees ?: defaults.faceDownToleranceDegrees,
            pickUpTiltDegrees = pickUpTiltDegrees ?: defaults.pickUpTiltDegrees,
            pickUpShakeMs2 = pickUpShakeMs2 ?: defaults.pickUpShakeMs2,
            pickUpMinRestMs = pickUpMinRestMs ?: defaults.pickUpMinRestMs,
            pickUpConfirmMs = pickUpConfirmMs ?: defaults.pickUpConfirmMs,
            pauseInBatterySaver = pauseInBatterySaver ?: defaults.pauseInBatterySaver,
        )
    }

    private fun CaptureLayer.toCaptureSettings(): CaptureSettings {
        val defaults = CaptureSettings()
        return CaptureSettings(
            modeId = modeId?.trim()?.takeIf { it.isNotEmpty() },
            instructions = instructions?.trim().orEmpty(),
            sinks = sinks?.map(::parseSink) ?: defaults.sinks,
            localMaxCaptures = localMaxCaptures ?: defaults.localMaxCaptures,
            includeTranscript = includeTranscript ?: defaults.includeTranscript,
            maxTokens = maxTokens ?: defaults.maxTokens,
            maxListenMs = maxListenMs ?: defaults.maxListenMs,
        )
    }

    private fun parseSink(value: String): SinkType {
        val expected = SinkType.entries.joinToString { it.name.lowercase() }
        return SinkType.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("unknown capture sink '$value' (expected one of $expected)")
    }

    private fun HistoryLayer.toHistorySettings(): HistorySettings {
        val defaults = HistorySettings()
        return HistorySettings(
            persist = persist ?: defaults.persist,
            retentionDays = retentionDays ?: defaults.retentionDays,
            maxMessagesPerConversation = maxMessagesPerConversation ?: defaults.maxMessagesPerConversation,
            storeImages = storeImages ?: defaults.storeImages,
        )
    }

    private fun SpeechLayer.toSpeechSettings(): SpeechSettings = SpeechSettings(
        sttEngine = sttEngine?.let(::parseSttEngine) ?: SttEngine.NONE,
        modelUrl = modelUrl?.trim().orEmpty(),
        modelSha256 = modelSha256?.trim()?.lowercase().orEmpty(),
        maxListenMs = maxListenMs ?: SpeechSettings.DEFAULT_MAX_LISTEN_MS,
        ttsEngine = ttsEngine?.trim()?.takeIf { it.isNotEmpty() },
        ttsRate = ttsRate ?: 1.0f,
    )

    private fun parseSttEngine(value: String): SttEngine =
        SttEngine.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException(
                "unknown sttEngine '$value' (expected one of ${SttEngine.entries.joinToString {
                    it.name.lowercase()
                }})",
            )

    private fun CameraLayer.toCameraSettings(): CameraSettings = CameraSettings(
        lens = lens?.let(::parseLens) ?: CameraLens.AUTO,
        extraRotationDegrees = extraRotationDegrees ?: 0,
        maxLongEdgePx = maxLongEdgePx ?: CameraSettings.DEFAULT_MAX_LONG_EDGE_PX,
        jpegQuality = jpegQuality ?: CameraSettings.DEFAULT_JPEG_QUALITY,
        motor = motor?.toMotorSettings(),
    )

    /** An absent or empty sysfs path means "no motor control". */
    private fun CameraMotorLayer.toMotorSettings(): CameraMotorSettings? {
        val path = sysfsPath?.trim().orEmpty()
        if (path.isEmpty()) return null
        return CameraMotorSettings(
            sysfsPath = path,
            raisedValue = raisedValue.orEmpty().trim(),
            stowedValue = stowedValue.orEmpty().trim(),
        )
    }

    private fun LookLayer.toLookSettings(): LookSettings = LookSettings(
        prompts = prompts?.map { LookPrompt(it.id, it.label, it.question) } ?: LookSettings.DEFAULT_PROMPTS,
        modeId = modeId?.trim()?.takeIf { it.isNotEmpty() },
    )

    private fun parseLens(value: String): CameraLens {
        val expected = CameraLens.entries.joinToString { it.name.lowercase() }
        return CameraLens.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("unknown camera lens '$value' (expected one of $expected)")
    }

    private fun KeyBinding?.keyCodeOrNull(): String? =
        this?.keyCode?.trim()?.takeUnless { it.isEmpty() || it == KeyMapLayer.UNMAPPED }

    private fun ModeConfig.toMode(): Mode = Mode(
        id = id,
        name = name,
        model = model,
        systemPrompt = systemPrompt,
        speak = speak,
        effort = effort?.let(::parseEffort),
        maxTokens = maxTokens ?: Mode.DEFAULT_MAX_TOKENS,
        refusalFallback = refusalFallback,
    )

    private fun parseEffort(value: String): Effort =
        Effort.entries.firstOrNull { it.name.equals(value, ignoreCase = true) }
            ?: throw IllegalArgumentException(
                "unknown effort '$value' (expected one of ${Effort.entries.joinToString { it.name.lowercase() }})",
            )
}
