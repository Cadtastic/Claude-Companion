package dev.companion.feature.roomcheck

import dev.companion.domain.model.Finding
import dev.companion.domain.model.FindingConfidence
import dev.companion.domain.model.FindingKind
import dev.companion.domain.model.FindingReason
import dev.companion.domain.model.LanScanStatus
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.WifiScanStatus
import dev.companion.domain.model.WifiSecurity

internal fun Finding.title(): String {
    val name = subject.ifBlank { "(hidden name)" }
    return when (kind) {
        FindingKind.CAMERA_NETWORK -> "Camera-like Wi-Fi: $name"
        FindingKind.CAMERA_DEVICE -> "Camera-like device: ${subject.ifBlank { "(no name)" }}"
        FindingKind.LOOK_ALIKE_NETWORK -> "Look-alike Wi-Fi: $name"
    }
}

internal fun FindingConfidence.label(): String = when (this) {
    FindingConfidence.HIGH -> "Likely"
    FindingConfidence.MEDIUM -> "Possible"
    FindingConfidence.LOW -> "Weak hint"
}

internal fun FindingReason.message(): String = when (this) {
    is FindingReason.Vendor -> if (strong) "Made by camera maker $vendor" else "Chip or device by $vendor"
    is FindingReason.NameMatch -> "Name looks like: $label"
    is FindingReason.VideoService -> "Offers live video ($serviceType)"
    is FindingReason.SaysCamera -> "Announces itself as a $evidence"
    is FindingReason.LookAlike ->
        buildString {
            append(if (joined) "Copies the network you're on" else "Same name, different security")
            append(": ").append(stronger.label()).append(" and ").append(weaker.label())
            if (connectedToWeaker) append(". You're on the ${weaker.label()} copy: disconnect")
        }
}

internal fun signalLabel(dbm: Int, nearDbm: Int): String =
    if (dbm >= nearDbm) "Very close ($dbm dBm)" else "Signal $dbm dBm"

private fun WifiSecurity.label(): String = when (this) {
    WifiSecurity.OPEN -> "open"
    WifiSecurity.WEP -> "WEP"
    WifiSecurity.OWE -> "Enhanced Open"
    WifiSecurity.PERSONAL -> "password"
    WifiSecurity.ENTERPRISE -> "enterprise login"
}

/** A problem worth showing, or `null` when the Wi-Fi scan was fine. */
internal fun WifiScanStatus.problem(): String? = when (this) {
    WifiScanStatus.FRESH -> null
    WifiScanStatus.CACHED -> "Android limits Wi-Fi scans; showing its latest results."
    WifiScanStatus.NO_PERMISSION -> "Wi-Fi not scanned: allow location for the launcher."
    WifiScanStatus.LOCATION_OFF -> "Wi-Fi not scanned: turn on location."
    WifiScanStatus.WIFI_OFF -> "Wi-Fi not scanned: turn on Wi-Fi."
    WifiScanStatus.UNAVAILABLE -> "This device has no Wi-Fi scanner."
}

internal fun LanScanStatus.problem(): String? = when (this) {
    LanScanStatus.DONE -> null
    LanScanStatus.NOT_ON_WIFI -> "Join the room's Wi-Fi to also check devices on it."
    LanScanStatus.FAILED -> "This network blocked listening for devices."
}

internal fun ExplanationFailure.message(): String = when (this) {
    ExplanationFailure.Refused -> "Claude declined to explain this one."
    is ExplanationFailure.Llm ->
        when (error) {
            LlmError.MissingApiKey -> "No API key set, so Claude can't explain."
            LlmError.Unauthorized -> "API key rejected."
            LlmError.RateLimited -> "Rate limited; try again shortly."
            LlmError.Overloaded -> "Claude is busy; try again."
            LlmError.Network -> "No connection, so Claude can't explain. The findings above still stand."
            is LlmError.InvalidRequest -> "Claude rejected the request."
            is LlmError.Unknown -> "Claude error."
        }
}
