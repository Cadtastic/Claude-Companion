package dev.companion.data.alpr

import dev.companion.domain.reminders.Geo

/**
 * Reads the OpenStreetMap `direction` tag (wiki: Key:direction): degrees
 * clockwise from north (`270`), a compass point (`NE`, `WSW`), a range
 * (`45-135`, read as its middle going clockwise), or several of these
 * separated by `;`. Anything unreadable is skipped, so a camera with only
 * bad values counts as having no direction.
 */
internal object OsmDirection {
    private val POINTS =
        listOf("N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE", "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW")
            .mapIndexed { i, name -> name to i * 22.5 }
            .toMap()

    private const val MAX_VALUES = 8

    fun parse(value: String?): List<Double> {
        if (value.isNullOrBlank()) return emptyList()
        return value
            .split(';')
            .asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull(::one)
            .distinct()
            .take(MAX_VALUES)
            .toList()
    }

    private fun one(part: String): Double? {
        single(part)?.let { return it }
        // A range: split on a '-' that is not a leading minus sign.
        val dash = part.indexOf('-', startIndex = 1)
        if (dash < 0) return null
        val from = single(part.substring(0, dash).trim()) ?: return null
        val to = single(part.substring(dash + 1).trim()) ?: return null
        val span = Geo.normalizeDegrees(to - from)
        return Geo.normalizeDegrees(from + span / 2)
    }

    private fun single(text: String): Double? {
        POINTS[text.uppercase()]?.let { return it }
        val number = text.toDoubleOrNull() ?: return null
        if (number.isNaN() || number.isInfinite()) return null
        return Geo.normalizeDegrees(number)
    }
}
