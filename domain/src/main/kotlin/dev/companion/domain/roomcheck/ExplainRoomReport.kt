package dev.companion.domain.roomcheck

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.ChatRequest
import dev.companion.domain.model.Finding
import dev.companion.domain.model.FindingReason
import dev.companion.domain.model.LanScanStatus
import dev.companion.domain.model.Message
import dev.companion.domain.model.RoomCheckSettings
import dev.companion.domain.model.RoomReport
import dev.companion.domain.model.WifiScanStatus
import dev.companion.domain.port.LlmGateway
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/**
 * Asks Claude to explain a [RoomReport] in plain words (F18, ADR-0024), with
 * one stateless request that never enters the conversation history.
 *
 * What is sent is deliberately thin: kinds of finding, reasons, maker names
 * and signal strength. MAC and IP addresses never leave the device, and
 * network or device names only with `shareNamesWithClaude`, because they can
 * reveal where the user is staying.
 */
public class ExplainRoomReport(private val llm: LlmGateway, private val settings: SettingsRepository) {
    public operator fun invoke(report: RoomReport): Flow<ChatDelta> = flow {
        val current = settings.settings.first()
        val config = current.roomCheck
        val mode = config.modeId?.let(current::mode) ?: current.defaultMode
        val request =
            ChatRequest(
                model = mode.model,
                systemPrompt = config.prompt,
                messages = listOf(Message.user(describe(report, config))),
                maxTokens = config.maxTokens,
                effort = mode.effort,
                refusalFallback = mode.refusalFallback,
            )
        emitAll(llm.stream(request))
    }

    public companion object {
        /** The report as plain text. Names that came from devices are untrusted: quoted and on one line. */
        public fun describe(report: RoomReport, config: RoomCheckSettings): String = buildString {
            append("Room check results.\n")
            append("Wi-Fi networks seen: ").append(report.networksSeen)
            append(" (").append(report.wifi.status.describe()).append(").\n")
            append("Joined Wi-Fi: ")
            append(
                when {
                    report.wifi.joined == null -> "none"
                    config.shareNamesWithClaude -> report.wifi.joined.ssid.quotedName()
                    else -> "yes (name withheld)"
                },
            )
            append(".\n")
            append("Devices that announced themselves on it: ").append(report.devicesSeen)
            append(" (").append(report.lan.status.describe()).append(").\n")
            if (report.findings.isEmpty()) {
                append("Findings: none.\n")
            } else {
                append("Findings, strongest first:\n")
                report.findings.take(MAX_FINDINGS).forEachIndexed { index, finding ->
                    append(index + 1).append(". ").append(finding.describe(config)).append('\n')
                }
                if (report.findings.size > MAX_FINDINGS) {
                    append("(").append(report.findings.size - MAX_FINDINGS).append(" weaker findings left out)\n")
                }
            }
        }

        private fun Finding.describe(config: RoomCheckSettings): String = buildString {
            append(kind.name.lowercase().replace('_', ' '))
            append(", confidence ").append(confidence.name.lowercase())
            if (config.shareNamesWithClaude && subject.isNotBlank()) append(", name ").append(subject.quotedName())
            signalDbm?.let { dbm ->
                append(", signal ").append(dbm).append(" dBm")
                if (dbm >= config.nearSignalDbm) append(" (very close)")
            }
            append(". Reasons: ")
            append(reasons.joinToString("; ") { it.describe(config.shareNamesWithClaude) })
        }

        private fun FindingReason.describe(shareNames: Boolean): String = when (this) {
            is FindingReason.Vendor ->
                "MAC prefix belongs to " + vendor.quoted() +
                    if (strong) " (camera maker)" else " (also makes other things)"
            is FindingReason.NameMatch -> "name looks like " + label.quoted()
            is FindingReason.VideoService -> "offers video service " + serviceType.quoted()
            is FindingReason.SaysCamera -> "announces itself as " + evidence.quoted()
            is FindingReason.LookAlike ->
                buildString {
                    append(if (joined) "copies the name of the network you joined" else "two networks share a name")
                    if (shareNames) append(' ').append(ssid.quotedName())
                    append(": one is ").append(stronger.name.lowercase())
                    append(", another is ").append(weaker.name.lowercase())
                    if (connectedToWeaker) append("; the device is connected to the weaker one")
                }
        }

        private fun WifiScanStatus.describe(): String = when (this) {
            WifiScanStatus.FRESH -> "fresh scan"
            WifiScanStatus.CACHED -> "Android limited scans, so these are slightly older results"
            WifiScanStatus.NO_PERMISSION -> "not scanned: location permission missing"
            WifiScanStatus.LOCATION_OFF -> "not scanned: location is off"
            WifiScanStatus.WIFI_OFF -> "not scanned: Wi-Fi is off"
            WifiScanStatus.UNAVAILABLE -> "not scanned: no Wi-Fi scanner"
        }

        private fun LanScanStatus.describe(): String = when (this) {
            LanScanStatus.DONE -> "listened"
            LanScanStatus.NOT_ON_WIFI -> "not checked: not on Wi-Fi"
            LanScanStatus.FAILED -> "not checked: the network blocked listening"
        }

        /** One quoted line; separators, bidi and quote marks cannot break out of it. */
        private fun String.quoted(): String = "\"" + UntrustedText.oneLine(this, MAX_FIELD_CHARS) + "\""

        /** A device- or network-chosen name, with MAC-like runs hidden as well. */
        private fun String.quotedName(): String = UntrustedText.withoutHardwareIds(this).quoted()

        private const val MAX_FINDINGS = 20
        private const val MAX_FIELD_CHARS = 64
    }
}
