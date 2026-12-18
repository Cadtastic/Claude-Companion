package dev.companion.domain.panic

import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicMessage
import dev.companion.domain.model.PanicSettings
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Writes the words contacts read (F17). Every alert says plainly that no
 * emergency service was contacted, because the R1 is data-only and cannot
 * call or text anyone (ADR-0023).
 */
public object PanicMessages {
    public const val NO_EMERGENCY_SERVICES: String =
        "This is not an emergency call: no emergency service has been contacted."

    public const val DEFAULT_ALERT_TEXT: String =
        "I pressed my panic button and may need help. Please try to reach me now. " +
            "If you can't, consider calling emergency services for me."

    public fun build(
        alertId: String,
        event: PanicEvent,
        sequence: Int,
        sentAtMillis: Long,
        userText: String,
        fix: LocationFix?,
        batteryPercent: Int?,
        settings: PanicSettings,
    ): PanicMessage {
        val mapUrl = fix?.let { mapUrl(settings.mapUrlTemplate, it) }
        val lines = mutableListOf<String>()
        when (event) {
            PanicEvent.ALERT -> {
                lines += userText.trim().ifEmpty { DEFAULT_ALERT_TEXT }
                lines += NO_EMERGENCY_SERVICES
            }
            PanicEvent.UPDATE -> lines += "Panic alert still active."
            PanicEvent.SAFE -> lines += "I'm safe now. The panic alert has ended."
            PanicEvent.DURESS ->
                lines +=
                    "The alert was cancelled with my duress PIN: someone may be forcing me to stop it. " +
                    "Treat it as still active. Location updates will continue in secret."
            PanicEvent.EXPIRED ->
                lines +=
                    "Location updates stopped after ${settings.maxDurationMinutes} minutes. " +
                    "The alert was never marked safe."
            PanicEvent.TEST -> lines += "This is a test of my panic button. No action needed."
        }
        if (event != PanicEvent.SAFE) lines += describeLocation(fix)
        mapUrl?.let { if (event != PanicEvent.SAFE) lines += it }
        if (batteryPercent != null && settings.includeBattery && event != PanicEvent.SAFE) {
            lines += "Battery $batteryPercent%."
        }
        return PanicMessage(
            alertId = alertId,
            event = event,
            sequence = sequence,
            sentAtMillis = sentAtMillis,
            title = title(event),
            text = lines.joinToString("\n"),
            location = fix.takeIf { event != PanicEvent.SAFE },
            mapUrl = mapUrl.takeIf { event != PanicEvent.SAFE },
            batteryPercent = batteryPercent.takeIf { settings.includeBattery && event != PanicEvent.SAFE },
        )
    }

    /** Titles stay ASCII so every HTTP stack can send them as a header. */
    public fun title(event: PanicEvent): String = when (event) {
        PanicEvent.ALERT -> "EMERGENCY ALERT"
        PanicEvent.UPDATE -> "Emergency alert: location update"
        PanicEvent.SAFE -> "Emergency alert ended: safe"
        PanicEvent.DURESS -> "DURESS: emergency alert NOT over"
        PanicEvent.EXPIRED -> "Emergency alert: updates stopped"
        PanicEvent.TEST -> "Panic button test"
    }

    internal fun describeLocation(fix: LocationFix?): String {
        if (fix == null) return "Location not available."
        val at = Instant.ofEpochMilli(fix.timeMillis).truncatedTo(ChronoUnit.SECONDS)
        return String.format(
            Locale.ROOT,
            "Location %.5f, %.5f (within about %d m, at %s).",
            fix.point.latitude,
            fix.point.longitude,
            fix.accuracyMeters.roundToInt(),
            at,
        )
    }

    internal fun mapUrl(template: String, fix: LocationFix): String? {
        if (template.isEmpty()) return null
        val lat = String.format(Locale.ROOT, "%.5f", fix.point.latitude)
        val lon = String.format(Locale.ROOT, "%.5f", fix.point.longitude)
        return template.replace("{lat}", lat).replace("{lon}", lon)
    }
}
