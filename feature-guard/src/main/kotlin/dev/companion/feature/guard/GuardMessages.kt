package dev.companion.feature.guard

import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardReason
import dev.companion.domain.model.GuardStatus
import dev.companion.domain.model.LocationStatus

/** User-facing text for the guard screen; plain functions so they are easy to test and translate later. */
object GuardMessages {
    fun mode(mode: GuardMode): String = when (mode) {
        GuardMode.OFF -> "Off"
        GuardMode.ON -> "On"
        GuardMode.AUTO -> "Auto"
    }

    fun status(status: GuardStatus): String = when (status.reason) {
        GuardReason.DISABLED_IN_CONFIG -> "Guard disabled in guard.json"
        GuardReason.SWITCHED_OFF -> "Guard off"
        GuardReason.SWITCHED_ON -> "Guard on"
        GuardReason.AWAY -> "Guard on: away from home"
        GuardReason.NO_HOME_SET -> "Guard on: no home set yet"
        GuardReason.HOME_UNKNOWN -> "Guard on: checking whether you're home"
        GuardReason.AT_HOME -> "Guard paused: at home"
        GuardReason.BATTERY_CRITICAL -> "Guard paused: battery nearly empty"
        GuardReason.BATTERY_SAVER -> "Guard paused: saving battery"
    }

    fun notice(notice: GuardNotice): String = when (notice) {
        GuardNotice.HOME_PLACE_SAVED -> "Home place saved."
        GuardNotice.NO_FIX -> "No location fix. Try near a window."
        GuardNotice.FIX_TOO_POOR -> "Location too rough to mark home. Try again outside."
        GuardNotice.NOT_ON_WIFI -> "Not connected to Wi-Fi."
        GuardNotice.WIFI_ADDED -> "Home Wi-Fi added."
        GuardNotice.BLUETOOTH_ADDED -> "Home Bluetooth device added."
        GuardNotice.CLEARED -> "Home forgotten. Guard off."
        GuardNotice.SAVE_FAILED -> "Couldn't save that. Try again."
    }

    fun location(status: LocationStatus): String = when (status) {
        LocationStatus.READY -> ""
        else -> "Location is off or not allowed. Auto mode needs it for the home place and the Wi-Fi name."
    }

    const val APPROXIMATE_LOCATION: String =
        "Only approximate location is allowed. Android shows the Wi-Fi name only with precise location."

    fun coverage(featureIds: List<String>): String = if (featureIds.isEmpty()) {
        "No guarded features are installed yet. The switch is ready for them."
    } else {
        "Turns these on and off together: ${featureIds.joinToString { featureName(it) }}."
    }

    /** A guarded feature's name for people; its `guard.json` id when it has none here. */
    fun featureName(id: String): String = FEATURE_NAMES[id] ?: id

    private val FEATURE_NAMES: Map<String, String> = mapOf("alpr" to "plate-reader alerts (alpr)")
}
