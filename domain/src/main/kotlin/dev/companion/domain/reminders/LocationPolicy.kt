package dev.companion.domain.reminders

import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.FixRequest
import dev.companion.domain.model.PowerStatus
import dev.companion.domain.model.PowerTier
import dev.companion.domain.model.ReminderSettings

/**
 * Chooses how often, and how precisely, to ask for a fix (ADR-0017). The
 * closer the nearest geofence edge, the more often and the more precisely:
 *
 * - the interval is half the time it would take to reach the edge at
 *   `travelSpeedKmh`, kept within `minIntervalMs`..`maxIntervalMs`, and
 *   rounded down to a fixed ladder so small moves don't re-register;
 * - satellite fixes only within [HIGH_QUALITY_WITHIN_METERS] of an edge,
 *   low-power fixes beyond [LOW_POWER_BEYOND_METERS];
 * - fixes closer than a quarter of the edge distance are not delivered;
 * - on low battery and not charging, or in any power tier but NORMAL
 *   (ADR-0019), the interval is multiplied by `lowBatteryIntervalFactor`
 *   and satellite-only fixes are not used.
 *
 * With no edge known yet (watching just started), it asks for a prompt,
 * balanced fix.
 */
public object LocationPolicy {
    public const val HIGH_QUALITY_WITHIN_METERS: Double = 1_000.0
    public const val LOW_POWER_BEYOND_METERS: Double = 20_000.0
    private const val MAX_MIN_DISTANCE_METERS = 500.0
    private const val DISTANCE_STEP_METERS = 25

    /** Interval steps, in seconds; requests between steps round down. */
    private val LADDER_SECONDS = longArrayOf(10, 15, 30, 60, 120, 300, 600, 900, 1_800, 3_600, 7_200, 14_400)

    public fun next(
        nearestEdgeMeters: Double?,
        power: PowerStatus,
        settings: ReminderSettings,
        tier: PowerTier = PowerTier.NORMAL,
    ): FixRequest {
        val lowBattery =
            tier != PowerTier.NORMAL ||
                (!power.charging && (power.batteryPercent ?: 100) <= settings.lowBatteryPercent)
        val factor = if (lowBattery) settings.lowBatteryIntervalFactor else 1
        if (nearestEdgeMeters == null) {
            return FixRequest(settings.minIntervalMs * factor, minDistanceMeters = 0f, quality = FixQuality.BALANCED)
        }
        val speedMps = settings.travelSpeedKmh / 3.6
        val reachMs = (nearestEdgeMeters / speedMps * 1_000 / 2).toLong()
        val interval = snap(reachMs.coerceIn(settings.minIntervalMs, settings.maxIntervalMs), settings) * factor
        val quality =
            when {
                nearestEdgeMeters > LOW_POWER_BEYOND_METERS -> FixQuality.LOW_POWER
                nearestEdgeMeters > HIGH_QUALITY_WITHIN_METERS || lowBattery -> FixQuality.BALANCED
                else -> FixQuality.HIGH
            }
        val minDistance =
            ((nearestEdgeMeters / 4).coerceAtMost(MAX_MIN_DISTANCE_METERS).toInt() / DISTANCE_STEP_METERS) *
                DISTANCE_STEP_METERS
        return FixRequest(interval, minDistance.toFloat(), quality)
    }

    /** Rounds down to the ladder, never below the configured minimum. */
    private fun snap(intervalMs: Long, settings: ReminderSettings): Long {
        val step = LADDER_SECONDS.lastOrNull { it * 1_000 <= intervalMs }?.times(1_000) ?: intervalMs
        return step.coerceIn(settings.minIntervalMs, settings.maxIntervalMs)
    }
}
