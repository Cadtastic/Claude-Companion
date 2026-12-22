package dev.companion.data.config

import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.BriefSettings
import dev.companion.domain.model.Button
import dev.companion.domain.model.CalendarSettings
import dev.companion.domain.model.CalendarSourceType
import dev.companion.domain.model.CameraLens
import dev.companion.domain.model.CameraMotorSettings
import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.CameraSettings
import dev.companion.domain.model.CameraVendor
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.DataSaverMode
import dev.companion.domain.model.DetectorModel
import dev.companion.domain.model.DevAskSettings
import dev.companion.domain.model.DevPagerSettings
import dev.companion.domain.model.DimmingSettings
import dev.companion.domain.model.DisplaySettings
import dev.companion.domain.model.DistanceUnits
import dev.companion.domain.model.DockSettings
import dev.companion.domain.model.DuetOpenAs
import dev.companion.domain.model.Effort
import dev.companion.domain.model.GestureSettings
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardedSense
import dev.companion.domain.model.HistorySettings
import dev.companion.domain.model.HomeButton
import dev.companion.domain.model.Integrations
import dev.companion.domain.model.KeyMap
import dev.companion.domain.model.LookPrompt
import dev.companion.domain.model.LookSettings
import dev.companion.domain.model.Mode
import dev.companion.domain.model.NamePattern
import dev.companion.domain.model.NetworkSettings
import dev.companion.domain.model.OutboxSettings
import dev.companion.domain.model.PowerSettings
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.model.RedactionStyle
import dev.companion.domain.model.RegionKind
import dev.companion.domain.model.ReminderSettings
import dev.companion.domain.model.RepoRef
import dev.companion.domain.model.RoomCheckSettings
import dev.companion.domain.model.SaverSettings
import dev.companion.domain.model.ScanPower
import dev.companion.domain.model.SinkType
import dev.companion.domain.model.SpeechSettings
import dev.companion.domain.model.SttEngine
import dev.companion.domain.model.SystemBars
import dev.companion.domain.model.ToolSettings
import dev.companion.domain.model.TrackerKind
import dev.companion.domain.model.TrackerSettings
import dev.companion.domain.model.UnknownLocationPolicy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.time.LocalTime
import java.time.format.DateTimeParseException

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
        dock = overlayDock(base.dock, top.dock),
        gestures = overlayGestures(base.gestures, top.gestures),
        capture = overlayCapture(base.capture, top.capture),
        devPager = overlayDevPager(base.devPager, top.devPager),
        network = overlayNetwork(base.network, top.network),
        reminders = overlayReminders(base.reminders, top.reminders),
        tools = overlayTools(base.tools, top.tools),
        power = overlayPower(base.power, top.power),
        guard = overlayGuard(base.guard, top.guard),
        cameraReport = overlayCameraReport(base.cameraReport, top.cameraReport),
        roomCheck = overlayRoomCheck(base.roomCheck, top.roomCheck),
        trackers = overlayTrackers(base.trackers, top.trackers),
        alpr = overlayAlpr(base.alpr, top.alpr),
        panic = overlayPanic(base.panic, top.panic),
        privacy = overlayPrivacy(base.privacy, top.privacy),
        display = overlayDisplay(base.display, top.display),
    )

    private fun overlayTrackers(base: TrackersLayer?, top: TrackersLayer?): TrackersLayer? {
        if (base == null || top == null) return top ?: base
        return TrackersLayer(
            kinds = top.kinds ?: base.kinds,
            includeNearOwner = top.includeNearOwner ?: base.includeNearOwner,
            scanPower = top.scanPower ?: base.scanPower,
            scanWindowMs = top.scanWindowMs ?: base.scanWindowMs,
            scanPauseMs = top.scanPauseMs ?: base.scanPauseMs,
            saverScanWindowMs = top.saverScanWindowMs ?: base.saverScanWindowMs,
            saverScanPauseMs = top.saverScanPauseMs ?: base.saverScanPauseMs,
            reportDelayMs = top.reportDelayMs ?: base.reportDelayMs,
            minRssiDbm = top.minRssiDbm ?: base.minRssiDbm,
            fixIntervalMs = top.fixIntervalMs ?: base.fixIntervalMs,
            maxFixAccuracyMeters = top.maxFixAccuracyMeters ?: base.maxFixAccuracyMeters,
            maxFixAgeMs = top.maxFixAgeMs ?: base.maxFixAgeMs,
            pairWindowMs = top.pairWindowMs ?: base.pairWindowMs,
            placeSeparationMeters = top.placeSeparationMeters ?: base.placeSeparationMeters,
            minPlaces = top.minPlaces ?: base.minPlaces,
            minSpreadMeters = top.minSpreadMeters ?: base.minSpreadMeters,
            minFollowMs = top.minFollowMs ?: base.minFollowMs,
            forgetAfterMs = top.forgetAfterMs ?: base.forgetAfterMs,
            linkGapMs = top.linkGapMs ?: base.linkGapMs,
            realertAfterMs = top.realertAfterMs ?: base.realertAfterMs,
            maxTracked = top.maxTracked ?: base.maxTracked,
        )
    }

    private fun TrackersLayer.toTrackerSettings(): TrackerSettings {
        val defaults = TrackerSettings()
        return TrackerSettings(
            kinds = kinds?.map(::trackerKind)?.toSet() ?: defaults.kinds,
            includeNearOwner = includeNearOwner ?: defaults.includeNearOwner,
            scanPower = scanPower?.let(::scanPower) ?: defaults.scanPower,
            scanWindowMs = scanWindowMs ?: defaults.scanWindowMs,
            scanPauseMs = scanPauseMs ?: defaults.scanPauseMs,
            saverScanWindowMs = saverScanWindowMs ?: defaults.saverScanWindowMs,
            saverScanPauseMs = saverScanPauseMs ?: defaults.saverScanPauseMs,
            reportDelayMs = reportDelayMs ?: defaults.reportDelayMs,
            minRssiDbm = minRssiDbm ?: defaults.minRssiDbm,
            fixIntervalMs = fixIntervalMs ?: defaults.fixIntervalMs,
            maxFixAccuracyMeters = maxFixAccuracyMeters ?: defaults.maxFixAccuracyMeters,
            maxFixAgeMs = maxFixAgeMs ?: defaults.maxFixAgeMs,
            pairWindowMs = pairWindowMs ?: defaults.pairWindowMs,
            placeSeparationMeters = placeSeparationMeters ?: defaults.placeSeparationMeters,
            minPlaces = minPlaces ?: defaults.minPlaces,
            minSpreadMeters = minSpreadMeters ?: defaults.minSpreadMeters,
            minFollowMs = minFollowMs ?: defaults.minFollowMs,
            forgetAfterMs = forgetAfterMs ?: defaults.forgetAfterMs,
            linkGapMs = linkGapMs ?: defaults.linkGapMs,
            realertAfterMs = realertAfterMs ?: defaults.realertAfterMs,
            maxTracked = maxTracked ?: defaults.maxTracked,
        )
    }

    private fun trackerKind(name: String): TrackerKind =
        TrackerKind.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException(
                "trackers kind '$name' is unknown; use ${TrackerKind.entries.joinToString { it.name.lowercase() }}",
            )

    private fun scanPower(name: String): ScanPower =
        ScanPower.entries.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("trackers scanPower must be low_power or balanced, not '$name'")

    private fun overlayGuard(base: GuardLayer?, top: GuardLayer?): GuardLayer? {
        if (base == null || top == null) return top ?: base
        return GuardLayer(
            enabled = top.enabled ?: base.enabled,
            pauseWhenCritical = top.pauseWhenCritical ?: base.pauseWhenCritical,
            pauseInSaver = top.pauseInSaver ?: base.pauseInSaver,
            homeRadiusMeters = top.homeRadiusMeters ?: base.homeRadiusMeters,
            exitHysteresisMeters = top.exitHysteresisMeters ?: base.exitHysteresisMeters,
            maxFixAccuracyMeters = top.maxFixAccuracyMeters ?: base.maxFixAccuracyMeters,
            homeCheckIntervalMs = top.homeCheckIntervalMs ?: base.homeCheckIntervalMs,
            awayGraceMs = top.awayGraceMs ?: base.awayGraceMs,
            features = if (base.features == null || top.features == null) {
                top.features ?: base.features
            } else {
                base.features + top.features
            },
        )
    }

    private fun GuardLayer.toGuardSettings(): GuardSettings {
        val defaults = GuardSettings()
        return GuardSettings(
            enabled = enabled ?: defaults.enabled,
            pauseWhenCritical = pauseWhenCritical ?: defaults.pauseWhenCritical,
            pauseInSaver = pauseInSaver ?: defaults.pauseInSaver,
            homeRadiusMeters = homeRadiusMeters ?: defaults.homeRadiusMeters,
            exitHysteresisMeters = exitHysteresisMeters ?: defaults.exitHysteresisMeters,
            maxFixAccuracyMeters = maxFixAccuracyMeters ?: defaults.maxFixAccuracyMeters,
            homeCheckIntervalMs = homeCheckIntervalMs ?: defaults.homeCheckIntervalMs,
            awayGraceMs = awayGraceMs ?: defaults.awayGraceMs,
            features = features ?: defaults.features,
        )
    }

    private fun overlayCameraReport(base: CameraReportLayer?, top: CameraReportLayer?): CameraReportLayer? {
        if (base == null || top == null) return top ?: base
        return CameraReportLayer(
            enabled = top.enabled ?: base.enabled,
            modeId = top.modeId ?: base.modeId,
            apiBaseUrl = top.apiBaseUrl ?: base.apiBaseUrl,
            noteWebUrl = top.noteWebUrl ?: base.noteWebUrl,
            maxFixAccuracyMeters = top.maxFixAccuracyMeters ?: base.maxFixAccuracyMeters,
            fixTimeoutMs = top.fixTimeoutMs ?: base.fixTimeoutMs,
            nearbyRadiusMeters = top.nearbyRadiusMeters ?: base.nearbyRadiusMeters,
            maxTokens = top.maxTokens ?: base.maxTokens,
            maxListenMs = top.maxListenMs ?: base.maxListenMs,
            confirmTimeoutMs = top.confirmTimeoutMs ?: base.confirmTimeoutMs,
            disclosure = top.disclosure ?: base.disclosure,
            hashtags = top.hashtags ?: base.hashtags,
        )
    }

    private fun CameraReportLayer.toCameraReportSettings(): CameraReportSettings {
        val defaults = CameraReportSettings()
        return CameraReportSettings(
            enabled = enabled ?: defaults.enabled,
            modeId = modeId?.trim()?.takeIf { it.isNotEmpty() },
            apiBaseUrl =
            apiBaseUrl?.trim()?.takeIf { it.isNotEmpty() }?.let { if (it.endsWith("/")) it else "$it/" }
                ?: defaults.apiBaseUrl,
            noteWebUrl = noteWebUrl?.trim()?.takeIf { it.isNotEmpty() } ?: defaults.noteWebUrl,
            maxFixAccuracyMeters = maxFixAccuracyMeters ?: defaults.maxFixAccuracyMeters,
            fixTimeoutMs = fixTimeoutMs ?: defaults.fixTimeoutMs,
            nearbyRadiusMeters = nearbyRadiusMeters ?: defaults.nearbyRadiusMeters,
            maxTokens = maxTokens ?: defaults.maxTokens,
            maxListenMs = maxListenMs ?: defaults.maxListenMs,
            confirmTimeoutMs = confirmTimeoutMs ?: defaults.confirmTimeoutMs,
            disclosure = disclosure?.trim() ?: defaults.disclosure,
            hashtags = hashtags?.trim() ?: defaults.hashtags,
        )
    }

    private fun overlayPrivacy(base: PrivacyLayer?, top: PrivacyLayer?): PrivacyLayer? {
        if (base == null || top == null) return top ?: base
        return PrivacyLayer(
            redactPhotos = top.redactPhotos ?: base.redactPhotos,
            redact = top.redact ?: base.redact,
            style = top.style ?: base.style,
            marginPercent = top.marginPercent ?: base.marginPercent,
            faceMinScore = top.faceMinScore ?: base.faceMinScore,
            plateMinScore = top.plateMinScore ?: base.plateMinScore,
            plateTiles = top.plateTiles ?: base.plateTiles,
            faceModel = top.faceModel ?: base.faceModel,
            plateModel = top.plateModel ?: base.plateModel,
            sensitivePlaces = top.sensitivePlaces ?: base.sensitivePlaces,
            blockInSensitivePlaces = top.blockInSensitivePlaces ?: base.blockInSensitivePlaces,
            whenLocationUnknown = top.whenLocationUnknown ?: base.whenLocationUnknown,
            maxFixAgeMs = top.maxFixAgeMs ?: base.maxFixAgeMs,
            fixTimeoutMs = top.fixTimeoutMs ?: base.fixTimeoutMs,
            maxFixAccuracyMeters = top.maxFixAccuracyMeters ?: base.maxFixAccuracyMeters,
        )
    }

    private fun PrivacyLayer.toPrivacySettings(): PrivacyGuardSettings {
        val defaults = PrivacyGuardSettings()
        return PrivacyGuardSettings(
            redactPhotos = redactPhotos ?: defaults.redactPhotos,
            redact = redact?.map { parseNamed<RegionKind>(it, "privacy redact kind") }?.toSet() ?: defaults.redact,
            style = style?.let { parseNamed<RedactionStyle>(it, "privacy style") } ?: defaults.style,
            marginPercent = marginPercent ?: defaults.marginPercent,
            faceMinScore = faceMinScore ?: defaults.faceMinScore,
            plateMinScore = plateMinScore ?: defaults.plateMinScore,
            plateTiles = plateTiles ?: defaults.plateTiles,
            faceModel = faceModel?.let { DetectorModel(it.url.trim(), it.sha256.trim()) } ?: defaults.faceModel,
            plateModel = plateModel?.let { DetectorModel(it.url.trim(), it.sha256.trim()) } ?: defaults.plateModel,
            sensitivePlaces = sensitivePlaces ?: defaults.sensitivePlaces,
            blockInSensitivePlaces =
            blockInSensitivePlaces?.map {
                parseNamed<GuardedSense>(it, "privacy blockInSensitivePlaces entry")
            }?.toSet()
                ?: defaults.blockInSensitivePlaces,
            whenLocationUnknown =
            whenLocationUnknown?.let { parseNamed<UnknownLocationPolicy>(it, "privacy whenLocationUnknown") }
                ?: defaults.whenLocationUnknown,
            maxFixAgeMs = maxFixAgeMs ?: defaults.maxFixAgeMs,
            fixTimeoutMs = fixTimeoutMs ?: defaults.fixTimeoutMs,
            maxFixAccuracyMeters = maxFixAccuracyMeters ?: defaults.maxFixAccuracyMeters,
        )
    }

    private inline fun <reified E : Enum<E>> parseNamed(value: String, what: String): E {
        val entries = enumValues<E>()
        return entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException(
                "unknown $what '$value' (expected one of ${entries.joinToString { it.name.lowercase() }})",
            )
    }

    private fun overlayAlpr(base: AlprLayer?, top: AlprLayer?): AlprLayer? {
        if (base == null || top == null) return top ?: base
        return AlprLayer(
            enabled = top.enabled ?: base.enabled,
            overpassUrl = top.overpassUrl ?: base.overpassUrl,
            areaRadiusMeters = top.areaRadiusMeters ?: base.areaRadiusMeters,
            areaGridMeters = top.areaGridMeters ?: base.areaGridMeters,
            edgeMarginMeters = top.edgeMarginMeters ?: base.edgeMarginMeters,
            refreshAfterMs = top.refreshAfterMs ?: base.refreshAfterMs,
            retryAfterMs = top.retryAfterMs ?: base.retryAfterMs,
            refreshWhenSavingData = top.refreshWhenSavingData ?: base.refreshWhenSavingData,
            alertDistanceMeters = top.alertDistanceMeters ?: base.alertDistanceMeters,
            facingToleranceDegrees = top.facingToleranceDegrees ?: base.facingToleranceDegrees,
            aheadToleranceDegrees = top.aheadToleranceDegrees ?: base.aheadToleranceDegrees,
            alertWhenDirectionUnknown = top.alertWhenDirectionUnknown ?: base.alertWhenDirectionUnknown,
            minHeadingMoveMeters = top.minHeadingMoveMeters ?: base.minHeadingMoveMeters,
            headingStaleMs = top.headingStaleMs ?: base.headingStaleMs,
            maxFixAccuracyMeters = top.maxFixAccuracyMeters ?: base.maxFixAccuracyMeters,
            manufacturers = top.manufacturers ?: base.manufacturers,
            speak = top.speak ?: base.speak,
            notify = top.notify ?: base.notify,
            units = top.units ?: base.units,
            minIntervalMs = top.minIntervalMs ?: base.minIntervalMs,
            maxIntervalMs = top.maxIntervalMs ?: base.maxIntervalMs,
            travelSpeedKmh = top.travelSpeedKmh ?: base.travelSpeedKmh,
            saverIntervalFactor = top.saverIntervalFactor ?: base.saverIntervalFactor,
            maxCameras = top.maxCameras ?: base.maxCameras,
        )
    }

    private fun AlprLayer.toAlprSettings(): AlprSettings {
        val defaults = AlprSettings()
        return AlprSettings(
            enabled = enabled ?: defaults.enabled,
            overpassUrl = overpassUrl?.trim()?.takeIf { it.isNotEmpty() } ?: defaults.overpassUrl,
            areaRadiusMeters = areaRadiusMeters ?: defaults.areaRadiusMeters,
            areaGridMeters = areaGridMeters ?: defaults.areaGridMeters,
            edgeMarginMeters = edgeMarginMeters ?: defaults.edgeMarginMeters,
            refreshAfterMs = refreshAfterMs ?: defaults.refreshAfterMs,
            retryAfterMs = retryAfterMs ?: defaults.retryAfterMs,
            refreshWhenSavingData = refreshWhenSavingData ?: defaults.refreshWhenSavingData,
            alertDistanceMeters = alertDistanceMeters ?: defaults.alertDistanceMeters,
            facingToleranceDegrees = facingToleranceDegrees ?: defaults.facingToleranceDegrees,
            aheadToleranceDegrees = aheadToleranceDegrees ?: defaults.aheadToleranceDegrees,
            alertWhenDirectionUnknown = alertWhenDirectionUnknown ?: defaults.alertWhenDirectionUnknown,
            minHeadingMoveMeters = minHeadingMoveMeters ?: defaults.minHeadingMoveMeters,
            headingStaleMs = headingStaleMs ?: defaults.headingStaleMs,
            maxFixAccuracyMeters = maxFixAccuracyMeters ?: defaults.maxFixAccuracyMeters,
            manufacturers = manufacturers?.map { it.trim() }?.filter { it.isNotEmpty() } ?: defaults.manufacturers,
            speak = speak ?: defaults.speak,
            notify = notify ?: defaults.notify,
            units = units?.let(::distanceUnits) ?: defaults.units,
            minIntervalMs = minIntervalMs ?: defaults.minIntervalMs,
            maxIntervalMs = maxIntervalMs ?: defaults.maxIntervalMs,
            travelSpeedKmh = travelSpeedKmh ?: defaults.travelSpeedKmh,
            saverIntervalFactor = saverIntervalFactor ?: defaults.saverIntervalFactor,
            maxCameras = maxCameras ?: defaults.maxCameras,
        )
    }

    private fun distanceUnits(value: String): DistanceUnits = when (value.trim().lowercase()) {
        "metric" -> DistanceUnits.METRIC
        "imperial" -> DistanceUnits.IMPERIAL
        else -> throw IllegalArgumentException("alpr units must be metric or imperial, not '$value'")
    }

    private fun overlayRoomCheck(base: RoomCheckLayer?, top: RoomCheckLayer?): RoomCheckLayer? {
        if (base == null || top == null) return top ?: base
        return RoomCheckLayer(
            listenMs = top.listenMs ?: base.listenMs,
            wifiScanTimeoutMs = top.wifiScanTimeoutMs ?: base.wifiScanTimeoutMs,
            sendDiscoveryQueries = top.sendDiscoveryQueries ?: base.sendDiscoveryQueries,
            explainWithClaude = top.explainWithClaude ?: base.explainWithClaude,
            shareNamesWithClaude = top.shareNamesWithClaude ?: base.shareNamesWithClaude,
            modeId = top.modeId ?: base.modeId,
            maxTokens = top.maxTokens ?: base.maxTokens,
            prompt = top.prompt ?: base.prompt,
            nearSignalDbm = top.nearSignalDbm ?: base.nearSignalDbm,
            vendors = top.vendors ?: base.vendors,
            namePatterns = top.namePatterns ?: base.namePatterns,
            videoServiceTypes = top.videoServiceTypes ?: base.videoServiceTypes,
        )
    }

    private fun RoomCheckLayer.toRoomCheckSettings(): RoomCheckSettings {
        val defaults = RoomCheckSettings()
        return RoomCheckSettings(
            listenMs = listenMs ?: defaults.listenMs,
            wifiScanTimeoutMs = wifiScanTimeoutMs ?: defaults.wifiScanTimeoutMs,
            sendDiscoveryQueries = sendDiscoveryQueries ?: defaults.sendDiscoveryQueries,
            explainWithClaude = explainWithClaude ?: defaults.explainWithClaude,
            shareNamesWithClaude = shareNamesWithClaude ?: defaults.shareNamesWithClaude,
            modeId = modeId?.takeIf { it.isNotBlank() },
            maxTokens = maxTokens ?: defaults.maxTokens,
            prompt = prompt?.trim()?.takeIf { it.isNotEmpty() } ?: defaults.prompt,
            nearSignalDbm = nearSignalDbm ?: defaults.nearSignalDbm,
            vendors =
            vendors?.map { vendor ->
                require(vendor.name.isNotBlank()) { "roomCheck vendor name must not be blank" }
                CameraVendor(
                    name = vendor.name.trim(),
                    strong = isStrong(vendor.confidence, "vendor ${vendor.name}"),
                    ouis = vendor.ouis.map { it.trim().lowercase().replace('-', ':') }.toSet(),
                )
            } ?: defaults.vendors,
            namePatterns =
            namePatterns?.map { pattern ->
                require(pattern.label.isNotBlank()) { "roomCheck name pattern label must not be blank" }
                NamePattern(
                    label = pattern.label.trim(),
                    regex = pattern.regex,
                    strong = isStrong(pattern.confidence, "pattern ${pattern.label}"),
                )
            } ?: defaults.namePatterns,
            videoServiceTypes =
            videoServiceTypes
                ?.map { it.trim().lowercase().removeSuffix(".").removeSuffix(".local") }
                ?.filter { it.isNotEmpty() }
                ?.onEach { type ->
                    require(SERVICE_TYPE.matches(type)) {
                        "roomCheck videoServiceTypes entry '$type' must look like _name._tcp or _name._udp"
                    }
                }
                ?.toSet()
                ?: defaults.videoServiceTypes,
        )
    }

    /** An RFC 6763 service type: an underscore label of up to 15 characters, then `_tcp` or `_udp`. */
    private val SERVICE_TYPE = Regex("_[a-z0-9]([a-z0-9-]{0,14})\\._(tcp|udp)")

    private fun isStrong(confidence: String, what: String): Boolean = when (confidence.trim().lowercase()) {
        "strong" -> true
        "weak" -> false
        else -> throw IllegalArgumentException("roomCheck $what: confidence must be strong or weak, not '$confidence'")
    }

    private fun overlayDisplay(base: DisplayLayer?, top: DisplayLayer?): DisplayLayer? {
        if (base == null || top == null) return top ?: base
        return DisplayLayer(
            textScale = top.textScale ?: base.textScale,
            textScaleSteps = top.textScaleSteps ?: base.textScaleSteps,
            homeButtons = top.homeButtons ?: base.homeButtons,
            homeColumns = top.homeColumns ?: base.homeColumns,
            systemBars = overlaySystemBars(base.systemBars, top.systemBars),
        )
    }

    private fun overlaySystemBars(base: SystemBarsLayer?, top: SystemBarsLayer?): SystemBarsLayer? {
        if (base == null || top == null) return top ?: base
        return SystemBarsLayer(
            hideNavigationBar = top.hideNavigationBar ?: base.hideNavigationBar,
            hideStatusBar = top.hideStatusBar ?: base.hideStatusBar,
        )
    }

    private fun DisplayLayer.toDisplaySettings(): DisplaySettings {
        val defaults = DisplaySettings()
        val steps = textScaleSteps ?: defaults.textScaleSteps
        val wanted = textScale ?: defaults.textScale
        // A layer that only changes the steps must not void the default (and with it every other override).
        return DisplaySettings(
            textScale = steps.minByOrNull { kotlin.math.abs(it - wanted) } ?: wanted,
            textScaleSteps = steps,
            homeButtons = homeButtons?.map(::homeButton) ?: defaults.homeButtons,
            homeColumns = homeColumns ?: defaults.homeColumns,
            systemBars =
            SystemBars(
                hideNavigationBar = systemBars?.hideNavigationBar ?: defaults.systemBars.hideNavigationBar,
                hideStatusBar = systemBars?.hideStatusBar ?: defaults.systemBars.hideStatusBar,
            ),
        )
    }

    private fun homeButton(id: String): HomeButton = HomeButton.fromId(id)
        ?: throw IllegalArgumentException(
            "unknown home button '$id' (expected one of ${HomeButton.entries.joinToString { it.id }})",
        )

    private fun overlayPower(base: PowerLayer?, top: PowerLayer?): PowerLayer? {
        if (base == null || top == null) return top ?: base
        return PowerLayer(
            saverBelowPercent = top.saverBelowPercent ?: base.saverBelowPercent,
            criticalBelowPercent = top.criticalBelowPercent ?: base.criticalBelowPercent,
            followSystemSaver = top.followSystemSaver ?: base.followSystemSaver,
            pauseRemindersWhenCritical = top.pauseRemindersWhenCritical ?: base.pauseRemindersWhenCritical,
        )
    }

    private fun PowerLayer.toPowerSettings(): PowerSettings {
        val defaults = PowerSettings()
        return PowerSettings(
            saverBelowPercent = saverBelowPercent ?: defaults.saverBelowPercent,
            criticalBelowPercent = criticalBelowPercent ?: defaults.criticalBelowPercent,
            followSystemSaver = followSystemSaver ?: defaults.followSystemSaver,
            pauseRemindersWhenCritical = pauseRemindersWhenCritical ?: defaults.pauseRemindersWhenCritical,
        )
    }

    private fun overlayTools(base: ToolsLayer?, top: ToolsLayer?): ToolsLayer? {
        if (base == null || top == null) return top ?: base
        return ToolsLayer(
            enabled = top.enabled ?: base.enabled,
            maxRoundsPerAnswer = top.maxRoundsPerAnswer ?: base.maxRoundsPerAnswer,
            confirmTimeoutSeconds = top.confirmTimeoutSeconds ?: base.confirmTimeoutSeconds,
            maxResultChars = top.maxResultChars ?: base.maxResultChars,
            listCacheMinutes = top.listCacheMinutes ?: base.listCacheMinutes,
            trustReadOnlyHints = top.trustReadOnlyHints ?: base.trustReadOnlyHints,
            speakConfirmations = top.speakConfirmations ?: base.speakConfirmations,
            instructions = top.instructions ?: base.instructions,
        )
    }

    private fun ToolsLayer.toToolSettings(): ToolSettings {
        val defaults = ToolSettings()
        return ToolSettings(
            enabled = enabled ?: defaults.enabled,
            maxRoundsPerAnswer = maxRoundsPerAnswer ?: defaults.maxRoundsPerAnswer,
            confirmTimeoutSeconds = confirmTimeoutSeconds ?: defaults.confirmTimeoutSeconds,
            maxResultChars = maxResultChars ?: defaults.maxResultChars,
            listCacheMinutes = listCacheMinutes ?: defaults.listCacheMinutes,
            trustReadOnlyHints = trustReadOnlyHints ?: defaults.trustReadOnlyHints,
            speakConfirmations = speakConfirmations ?: defaults.speakConfirmations,
            instructions = instructions?.trim() ?: defaults.instructions,
        )
    }

    private fun overlayDevPager(base: DevPagerLayer?, top: DevPagerLayer?): DevPagerLayer? {
        if (base == null || top == null) return top ?: base
        return DevPagerLayer(
            apiBaseUrl = top.apiBaseUrl ?: base.apiBaseUrl,
            apiVersion = top.apiVersion ?: base.apiVersion,
            repos = top.repos ?: base.repos,
            maxPullRequestsPerRepo = top.maxPullRequestsPerRepo ?: base.maxPullRequestsPerRepo,
            includeDrafts = top.includeDrafts ?: base.includeDrafts,
            sessionBranchPrefixes = top.sessionBranchPrefixes ?: base.sessionBranchPrefixes,
            refreshMinutes = top.refreshMinutes ?: base.refreshMinutes,
            ask = overlayDevAsk(base.ask, top.ask),
        )
    }

    private fun overlayDevAsk(base: DevAskLayer?, top: DevAskLayer?): DevAskLayer? {
        if (base == null || top == null) return top ?: base
        return DevAskLayer(
            modeId = top.modeId ?: base.modeId,
            prompt = top.prompt ?: base.prompt,
            maxTokens = top.maxTokens ?: base.maxTokens,
            includeLogTail = top.includeLogTail ?: base.includeLogTail,
            logTailLines = top.logTailLines ?: base.logTailLines,
            defaultQuestion = top.defaultQuestion ?: base.defaultQuestion,
            maxListenMs = top.maxListenMs ?: base.maxListenMs,
        )
    }

    private fun overlayNetwork(base: NetworkLayer?, top: NetworkLayer?): NetworkLayer? {
        if (base == null || top == null) return top ?: base
        return NetworkLayer(
            dataSaver = top.dataSaver ?: base.dataSaver,
            requireValidated = top.requireValidated ?: base.requireValidated,
            saver = overlayNetworkSaver(base.saver, top.saver),
            outbox = overlayNetworkOutbox(base.outbox, top.outbox),
        )
    }

    private fun overlayNetworkSaver(base: NetworkSaverLayer?, top: NetworkSaverLayer?): NetworkSaverLayer? {
        if (base == null || top == null) return top ?: base
        return NetworkSaverLayer(
            maxLongEdgePx = top.maxLongEdgePx ?: base.maxLongEdgePx,
            jpegQuality = top.jpegQuality ?: base.jpegQuality,
            modeId = top.modeId ?: base.modeId,
            downloadSpeechModel = top.downloadSpeechModel ?: base.downloadSpeechModel,
        )
    }

    private fun overlayNetworkOutbox(base: NetworkOutboxLayer?, top: NetworkOutboxLayer?): NetworkOutboxLayer? {
        if (base == null || top == null) return top ?: base
        return NetworkOutboxLayer(
            queueQuestions = top.queueQuestions ?: base.queueQuestions,
            queueLook = top.queueLook ?: base.queueLook,
            retryCaptures = top.retryCaptures ?: base.retryCaptures,
            maxItems = top.maxItems ?: base.maxItems,
            maxPhotos = top.maxPhotos ?: base.maxPhotos,
            maxAgeHours = top.maxAgeHours ?: base.maxAgeHours,
            maxAttempts = top.maxAttempts ?: base.maxAttempts,
            retryDelayMs = top.retryDelayMs ?: base.retryDelayMs,
            maxRetryDelayMs = top.maxRetryDelayMs ?: base.maxRetryDelayMs,
        )
    }

    private fun overlayDock(base: DockLayer?, top: DockLayer?): DockLayer? {
        if (base == null || top == null) return top ?: base
        return DockLayer(
            activateOnCharge = top.activateOnCharge ?: base.activateOnCharge,
            exitOnUnplug = top.exitOnUnplug ?: base.exitOnUnplug,
            clock = top.clock ?: base.clock,
            calendar = overlayDockCalendar(base.calendar, top.calendar),
            brief = overlayDockBrief(base.brief, top.brief),
            dimming = overlayDockDimming(base.dimming, top.dimming),
        )
    }

    private fun overlayDockCalendar(base: DockCalendarLayer?, top: DockCalendarLayer?): DockCalendarLayer? {
        if (base == null || top == null) return top ?: base
        return DockCalendarLayer(
            source = top.source ?: base.source,
            lookaheadHours = top.lookaheadHours ?: base.lookaheadHours,
            refreshMinutes = top.refreshMinutes ?: base.refreshMinutes,
            maxEvents = top.maxEvents ?: base.maxEvents,
        )
    }

    private fun overlayDockBrief(base: DockBriefLayer?, top: DockBriefLayer?): DockBriefLayer? {
        if (base == null || top == null) return top ?: base
        return DockBriefLayer(
            enabled = top.enabled ?: base.enabled,
            modeId = top.modeId ?: base.modeId,
            prompt = top.prompt ?: base.prompt,
            refreshMinutes = top.refreshMinutes ?: base.refreshMinutes,
            maxTokens = top.maxTokens ?: base.maxTokens,
            shareEventDetails = top.shareEventDetails ?: base.shareEventDetails,
            shareDuetDetails = top.shareDuetDetails ?: base.shareDuetDetails,
        )
    }

    private fun overlayDockDimming(base: DockDimmingLayer?, top: DockDimmingLayer?): DockDimmingLayer? {
        if (base == null || top == null) return top ?: base
        return DockDimmingLayer(
            keepScreenOn = top.keepScreenOn ?: base.keepScreenOn,
            dimAfterSeconds = top.dimAfterSeconds ?: base.dimAfterSeconds,
            dimBrightness = top.dimBrightness ?: base.dimBrightness,
            nightStart = top.nightStart ?: base.nightStart,
            nightEnd = top.nightEnd ?: base.nightEnd,
            nightBrightness = top.nightBrightness ?: base.nightBrightness,
        )
    }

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

    /** A missing or blank value keeps the default panel, like a blank proxyBaseUrl. */
    private fun duetOpenAs(value: String?): DuetOpenAs {
        if (value.isNullOrBlank()) return DuetOpenAs.PANEL
        return DuetOpenAs.fromId(value)
            ?: throw IllegalArgumentException("unknown duetOpenAs '$value' (expected panel or browser)")
    }

    private fun overlayIntegrations(base: IntegrationsLayer?, top: IntegrationsLayer?): IntegrationsLayer? {
        if (base == null || top == null) return top ?: base
        return IntegrationsLayer(
            duetBrowserPackage = top.duetBrowserPackage ?: base.duetBrowserPackage,
            duetUrl = top.duetUrl ?: base.duetUrl,
            duetNotificationOrigin = top.duetNotificationOrigin ?: base.duetNotificationOrigin,
            proxyBaseUrl = top.proxyBaseUrl ?: base.proxyBaseUrl,
            duetOpenAs = top.duetOpenAs ?: base.duetOpenAs,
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

    private fun overlayReminders(base: ReminderLayer?, top: ReminderLayer?): ReminderLayer? {
        if (base == null || top == null) return top ?: base
        return ReminderLayer(
            enabled = top.enabled ?: base.enabled,
            modeId = top.modeId ?: base.modeId,
            defaultRadiusMeters = top.defaultRadiusMeters ?: base.defaultRadiusMeters,
            exitHysteresisMeters = top.exitHysteresisMeters ?: base.exitHysteresisMeters,
            maxFixAccuracyMeters = top.maxFixAccuracyMeters ?: base.maxFixAccuracyMeters,
            minIntervalMs = top.minIntervalMs ?: base.minIntervalMs,
            maxIntervalMs = top.maxIntervalMs ?: base.maxIntervalMs,
            travelSpeedKmh = top.travelSpeedKmh ?: base.travelSpeedKmh,
            lowBatteryPercent = top.lowBatteryPercent ?: base.lowBatteryPercent,
            lowBatteryIntervalFactor = top.lowBatteryIntervalFactor ?: base.lowBatteryIntervalFactor,
            maxPlaces = top.maxPlaces ?: base.maxPlaces,
            maxReminders = top.maxReminders ?: base.maxReminders,
            speak = top.speak ?: base.speak,
            fixTimeoutMs = top.fixTimeoutMs ?: base.fixTimeoutMs,
            maxTokens = top.maxTokens ?: base.maxTokens,
            maxListenMs = top.maxListenMs ?: base.maxListenMs,
            pauseWhenStill = top.pauseWhenStill ?: base.pauseWhenStill,
            stillAfterMs = top.stillAfterMs ?: base.stillAfterMs,
            stillRadiusMeters = top.stillRadiusMeters ?: base.stillRadiusMeters,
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
                duetOpenAs = duetOpenAs(integrationsLayer.duetOpenAs),
            ),
            history = (history ?: HistoryLayer()).toHistorySettings(),
            speech = (speech ?: SpeechLayer()).toSpeechSettings(),
            camera = (camera ?: CameraLayer()).toCameraSettings(),
            look = (look ?: LookLayer()).toLookSettings(),
            dock = (dock ?: DockLayer()).toDockSettings(),
            gestures = (gestures ?: GesturesLayer()).toGestureSettings(),
            capture = (capture ?: CaptureLayer()).toCaptureSettings(),
            devPager = (devPager ?: DevPagerLayer()).toDevPagerSettings(),
            network = (network ?: NetworkLayer()).toNetworkSettings(),
            reminders = (reminders ?: ReminderLayer()).toReminderSettings(),
            tools = (tools ?: ToolsLayer()).toToolSettings(),
            power = (power ?: PowerLayer()).toPowerSettings(),
            guard = (guard ?: GuardLayer()).toGuardSettings(),
            cameraReport = (cameraReport ?: CameraReportLayer()).toCameraReportSettings(),
            roomCheck = (roomCheck ?: RoomCheckLayer()).toRoomCheckSettings(),
            trackers = (trackers ?: TrackersLayer()).toTrackerSettings(),
            alpr = (alpr ?: AlprLayer()).toAlprSettings(),
            panic = panic.toPanicSettings(),
            privacy = (privacy ?: PrivacyLayer()).toPrivacySettings(),
            display = (display ?: DisplayLayer()).toDisplaySettings(),
        )
    }

    private fun DevPagerLayer.toDevPagerSettings(): DevPagerSettings {
        val defaults = DevPagerSettings()
        return DevPagerSettings(
            apiBaseUrl = apiBaseUrl?.trim()?.removeSuffix("/")?.takeIf { it.isNotEmpty() } ?: defaults.apiBaseUrl,
            apiVersion = apiVersion?.trim()?.takeIf { it.isNotEmpty() } ?: defaults.apiVersion,
            repos = repos?.filter { it.isNotBlank() }?.map(RepoRef::parse) ?: defaults.repos,
            maxPullRequestsPerRepo = maxPullRequestsPerRepo ?: defaults.maxPullRequestsPerRepo,
            includeDrafts = includeDrafts ?: defaults.includeDrafts,
            sessionBranchPrefixes =
            sessionBranchPrefixes?.map { it.trim() }?.filter { it.isNotEmpty() } ?: defaults.sessionBranchPrefixes,
            refreshMinutes = refreshMinutes ?: defaults.refreshMinutes,
            ask = (ask ?: DevAskLayer()).toDevAskSettings(),
        )
    }

    private fun DevAskLayer.toDevAskSettings(): DevAskSettings {
        val defaults = DevAskSettings()
        return DevAskSettings(
            modeId = modeId?.trim()?.takeIf { it.isNotEmpty() },
            prompt = prompt?.takeIf { it.isNotBlank() } ?: defaults.prompt,
            maxTokens = maxTokens ?: defaults.maxTokens,
            includeLogTail = includeLogTail ?: defaults.includeLogTail,
            logTailLines = logTailLines ?: defaults.logTailLines,
            defaultQuestion = defaultQuestion?.takeIf { it.isNotBlank() } ?: defaults.defaultQuestion,
            maxListenMs = maxListenMs ?: defaults.maxListenMs,
        )
    }

    private fun NetworkLayer.toNetworkSettings(): NetworkSettings {
        val defaults = NetworkSettings()
        return NetworkSettings(
            dataSaver = dataSaver?.let(::parseDataSaver) ?: defaults.dataSaver,
            saver = (saver ?: NetworkSaverLayer()).toSaverSettings(),
            outbox = (outbox ?: NetworkOutboxLayer()).toOutboxSettings(),
            requireValidated = requireValidated ?: defaults.requireValidated,
        )
    }

    private fun NetworkSaverLayer.toSaverSettings(): SaverSettings {
        val defaults = SaverSettings()
        return SaverSettings(
            maxLongEdgePx = maxLongEdgePx ?: defaults.maxLongEdgePx,
            jpegQuality = jpegQuality ?: defaults.jpegQuality,
            modeId = modeId?.trim()?.takeIf { it.isNotEmpty() },
            downloadSpeechModel = downloadSpeechModel ?: defaults.downloadSpeechModel,
        )
    }

    private fun NetworkOutboxLayer.toOutboxSettings(): OutboxSettings {
        val defaults = OutboxSettings()
        return OutboxSettings(
            queueQuestions = queueQuestions ?: defaults.queueQuestions,
            queueLook = queueLook ?: defaults.queueLook,
            retryCaptures = retryCaptures ?: defaults.retryCaptures,
            maxItems = maxItems ?: defaults.maxItems,
            maxPhotos = maxPhotos ?: defaults.maxPhotos,
            maxAgeHours = maxAgeHours ?: defaults.maxAgeHours,
            maxAttempts = maxAttempts ?: defaults.maxAttempts,
            retryDelayMs = retryDelayMs ?: defaults.retryDelayMs,
            maxRetryDelayMs = maxRetryDelayMs ?: defaults.maxRetryDelayMs,
        )
    }

    private fun parseDataSaver(value: String): DataSaverMode {
        val expected = DataSaverMode.entries.joinToString { it.name.lowercase() }
        return DataSaverMode.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("unknown dataSaver '$value' (expected one of $expected)")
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

    private fun DockLayer.toDockSettings(): DockSettings {
        val defaults = DockSettings()
        return DockSettings(
            activateOnCharge = activateOnCharge ?: defaults.activateOnCharge,
            exitOnUnplug = exitOnUnplug ?: defaults.exitOnUnplug,
            use24HourClock = clock?.let(::parseClock),
            calendar = (calendar ?: DockCalendarLayer()).toCalendarSettings(),
            brief = (brief ?: DockBriefLayer()).toBriefSettings(),
            dimming = (dimming ?: DockDimmingLayer()).toDimmingSettings(),
        )
    }

    private fun DockCalendarLayer.toCalendarSettings(): CalendarSettings = CalendarSettings(
        source = source?.let(::parseCalendarSource) ?: CalendarSourceType.NONE,
        lookaheadHours = lookaheadHours ?: CalendarSettings.DEFAULT_LOOKAHEAD_HOURS,
        refreshMinutes = refreshMinutes ?: CalendarSettings.DEFAULT_REFRESH_MINUTES,
        maxEvents = maxEvents ?: CalendarSettings.DEFAULT_MAX_EVENTS,
    )

    private fun DockBriefLayer.toBriefSettings(): BriefSettings {
        val defaults = BriefSettings()
        return BriefSettings(
            enabled = enabled ?: defaults.enabled,
            modeId = modeId?.trim()?.takeIf { it.isNotEmpty() },
            prompt = prompt?.takeIf { it.isNotBlank() } ?: defaults.prompt,
            refreshMinutes = refreshMinutes ?: defaults.refreshMinutes,
            maxTokens = maxTokens ?: defaults.maxTokens,
            shareEventDetails = shareEventDetails ?: defaults.shareEventDetails,
            shareDuetDetails = shareDuetDetails ?: defaults.shareDuetDetails,
        )
    }

    private fun DockDimmingLayer.toDimmingSettings(): DimmingSettings {
        val defaults = DimmingSettings()
        return DimmingSettings(
            keepScreenOn = keepScreenOn ?: defaults.keepScreenOn,
            dimAfterSeconds = dimAfterSeconds ?: defaults.dimAfterSeconds,
            dimBrightness = dimBrightness ?: defaults.dimBrightness,
            nightStart = if (nightStart == null) defaults.nightStart else parseTimeOfDay(nightStart),
            nightEnd = if (nightEnd == null) defaults.nightEnd else parseTimeOfDay(nightEnd),
            nightBrightness = nightBrightness ?: defaults.nightBrightness,
        )
    }

    /** `system` follows the device setting (`null`); `12h` and `24h` force a format. */
    private fun parseClock(value: String): Boolean? = when (value.trim().lowercase()) {
        "", "system" -> null
        "24h" -> true
        "12h" -> false
        else -> throw IllegalArgumentException("unknown dock clock '$value' (expected system, 12h or 24h)")
    }

    private fun parseCalendarSource(value: String): CalendarSourceType {
        val expected = CalendarSourceType.entries.joinToString { it.name.lowercase() }
        return CalendarSourceType.entries.firstOrNull { it.name.equals(value.trim(), ignoreCase = true) }
            ?: throw IllegalArgumentException("unknown calendar source '$value' (expected one of $expected)")
    }

    /** `HH:mm`, or empty for "off". */
    private fun parseTimeOfDay(value: String): LocalTime? {
        if (value.isBlank()) return null
        return try {
            LocalTime.parse(value.trim())
        } catch (e: DateTimeParseException) {
            throw IllegalArgumentException("invalid time of day '$value' (expected HH:mm)", e)
        }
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

    private fun ReminderLayer.toReminderSettings(): ReminderSettings {
        val defaults = ReminderSettings()
        return ReminderSettings(
            enabled = enabled ?: defaults.enabled,
            modeId = modeId?.trim()?.takeIf { it.isNotEmpty() },
            defaultRadiusMeters = defaultRadiusMeters ?: defaults.defaultRadiusMeters,
            exitHysteresisMeters = exitHysteresisMeters ?: defaults.exitHysteresisMeters,
            maxFixAccuracyMeters = maxFixAccuracyMeters ?: defaults.maxFixAccuracyMeters,
            minIntervalMs = minIntervalMs ?: defaults.minIntervalMs,
            maxIntervalMs = maxIntervalMs ?: defaults.maxIntervalMs,
            travelSpeedKmh = travelSpeedKmh ?: defaults.travelSpeedKmh,
            lowBatteryPercent = lowBatteryPercent ?: defaults.lowBatteryPercent,
            lowBatteryIntervalFactor = lowBatteryIntervalFactor ?: defaults.lowBatteryIntervalFactor,
            maxPlaces = maxPlaces ?: defaults.maxPlaces,
            maxReminders = maxReminders ?: defaults.maxReminders,
            speak = speak ?: defaults.speak,
            fixTimeoutMs = fixTimeoutMs ?: defaults.fixTimeoutMs,
            maxTokens = maxTokens ?: defaults.maxTokens,
            maxListenMs = maxListenMs ?: defaults.maxListenMs,
            pauseWhenStill = pauseWhenStill ?: defaults.pauseWhenStill,
            stillAfterMs = stillAfterMs ?: defaults.stillAfterMs,
            stillRadiusMeters = stillRadiusMeters ?: defaults.stillRadiusMeters,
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
