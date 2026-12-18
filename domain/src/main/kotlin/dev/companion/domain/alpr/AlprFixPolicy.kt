package dev.companion.domain.alpr

import dev.companion.domain.model.AlprSettings
import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.FixRequest
import dev.companion.domain.model.PowerTier

/**
 * How often to ask for a fix while watching for plate readers (ADR-0027).
 * Like location reminders (ADR-0017): the interval is half the time it
 * would take to reach the nearest camera's warning circle at
 * `travelSpeedKmh`, snapped to a short ladder so small moves do not restart
 * the location request. Satellite fixes are asked for only within 2 km of a
 * warning circle. The saver tier stretches the interval (ADR-0019).
 */
public object AlprFixPolicy {
    private val LADDER_MS =
        longArrayOf(1_000, 2_000, 3_000, 5_000, 10_000, 15_000, 30_000, 60_000, 120_000, 300_000, 600_000)
    private const val HIGH_WITHIN_METERS = 2_000.0
    private const val BALANCED_WITHIN_METERS = 15_000.0

    public fun requestFor(nearestMeters: Double?, tier: PowerTier, settings: AlprSettings): FixRequest {
        val slack = nearestMeters?.let { (it - settings.alertDistanceMeters).coerceAtLeast(0.0) }
        val base =
            if (slack == null) {
                settings.maxIntervalMs
            } else {
                val metersPerSecond = settings.travelSpeedKmh / 3.6
                snap((slack / metersPerSecond / 2 * 1_000).toLong())
            }
        val stretched = if (tier == PowerTier.NORMAL) base else base * settings.saverIntervalFactor
        val interval = stretched.coerceIn(settings.minIntervalMs, settings.maxIntervalMs)
        val quality =
            when {
                slack == null -> FixQuality.LOW_POWER
                slack <= HIGH_WITHIN_METERS -> FixQuality.HIGH
                slack <= BALANCED_WITHIN_METERS -> FixQuality.BALANCED
                else -> FixQuality.LOW_POWER
            }
        return FixRequest(interval, minDistanceMeters = 0f, quality = quality)
    }

    /** The largest ladder step not above [ms], or the smallest step. */
    private fun snap(ms: Long): Long = LADDER_MS.lastOrNull { it <= ms } ?: LADDER_MS.first()
}
