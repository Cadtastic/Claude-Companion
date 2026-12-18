package dev.companion.domain.network

import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.DataSaverMode
import dev.companion.domain.model.NetworkSettings

/**
 * Pure rules for behaving well away from Wi-Fi (F7, ADR-0018). Every screen
 * and use case asks these questions the same way.
 */
public object NetworkPolicy {
    /** True when requests have a reasonable chance of reaching the internet. */
    public fun isOnline(connectivity: Connectivity, settings: NetworkSettings): Boolean =
        connectivity.hasInternet && (connectivity.validated || !settings.requireValidated)

    /** True while the launcher should use less data. */
    public fun isSavingData(connectivity: Connectivity, settings: NetworkSettings): Boolean =
        when (settings.dataSaver) {
            DataSaverMode.ALWAYS -> true
            DataSaverMode.NEVER -> false
            DataSaverMode.AUTO -> connectivity.metered || connectivity.roaming || connectivity.systemDataSaver
        }

    /**
     * True when a large download (the speech model) may start now: online,
     * and either not saving data or allowed to download anyway.
     */
    public fun allowsLargeDownload(connectivity: Connectivity, settings: NetworkSettings): Boolean =
        isOnline(connectivity, settings) &&
            (!isSavingData(connectivity, settings) || settings.saver.downloadSpeechModel)

    /**
     * The settings to use while saving data: photos no larger than the saver
     * size and quality, and the saver mode as the default mode if one is set.
     * Values already smaller than the saver's are kept. Returns [settings]
     * unchanged when not saving.
     */
    public fun effectiveSettings(settings: CompanionSettings, connectivity: Connectivity): CompanionSettings {
        if (!isSavingData(connectivity, settings.network)) return settings
        val saver = settings.network.saver
        val camera =
            settings.camera.copy(
                maxLongEdgePx = minOf(settings.camera.maxLongEdgePx, saver.maxLongEdgePx),
                jpegQuality = minOf(settings.camera.jpegQuality, saver.jpegQuality),
            )
        return settings.copy(camera = camera, defaultModeId = saver.modeId ?: settings.defaultModeId)
    }
}
