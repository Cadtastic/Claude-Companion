package dev.companion.domain.alpr

import dev.companion.domain.model.AlprAlert
import dev.companion.domain.model.DistanceUnits
import java.util.Locale
import kotlin.math.roundToLong

/** The words of a plate-reader warning, short enough to hear while driving (ADR-0027). */
public object AlprMessages {
    private const val MAX_NAME = 40
    private const val FEET_PER_METER = 3.28084
    private const val FEET_PER_MILE = 5_280.0

    /** For example "Flock Safety plate reader ahead, 300 metres, facing you." */
    public fun spoken(alert: AlprAlert, units: DistanceUnits): String {
        val distance = distance(alert.distanceMeters, units)
        val head =
            if (alert.count > 1) {
                "${alert.count} plate readers ahead, nearest $distance"
            } else {
                val maker = alert.camera.manufacturer?.let(::cleanName)?.let { "$it " }.orEmpty()
                "${maker}plate reader ahead, $distance"
            }
        val tail = if (alert.facingYou) ", facing you." else "."
        return head.replaceFirstChar { it.uppercase(Locale.ROOT) } + tail
    }

    /** Rounded so it is easy to say: 50 m or 50 ft steps, then tenths of a kilometre or mile. */
    public fun distance(meters: Double, units: DistanceUnits): String = when (units) {
        DistanceUnits.METRIC ->
            if (meters < 1_000) {
                "${roundTo(meters, 50.0).coerceAtLeast(50)} metres"
            } else {
                "${tenths(meters / 1_000)} kilometres"
            }
        DistanceUnits.IMPERIAL -> {
            val feet = meters * FEET_PER_METER
            if (feet <
                1_000
            ) {
                "${roundTo(feet, 50.0).coerceAtLeast(50)} feet"
            } else {
                "${tenths(feet / FEET_PER_MILE)} miles"
            }
        }
    }

    private fun roundTo(value: Double, step: Double): Long = (value / step).roundToLong() * step.toLong()

    private fun tenths(value: Double): String = String.format(Locale.ROOT, "%.1f", value)

    /** Map text is written by anyone: keep letters, digits and simple punctuation, and keep it short. */
    internal fun cleanName(raw: String): String? = raw
        .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '&' || it == '.' }
        .trim()
        .replace(Regex(" +"), " ")
        .take(MAX_NAME)
        .trim()
        .takeIf { it.isNotEmpty() }
}
