package dev.companion.domain.model

/**
 * How hard the launcher should save power (ADR-0019). Features read the tier
 * from `PowerPolicy` instead of each checking the battery on its own.
 */
public enum class PowerTier {
    /** Plenty of battery or charging: features run as configured. */
    NORMAL,

    /** Battery saver is on, or the battery is low: features do less. */
    SAVER,

    /** The battery is nearly empty: optional background work stops. */
    CRITICAL,
}

/** `config/power.json` (docs/configuration.md#power). */
public data class PowerSettings(
    /** At or below this level, and not charging, the tier is at least [PowerTier.SAVER]. */
    val saverBelowPercent: Int = DEFAULT_SAVER_BELOW_PERCENT,
    /** At or below this level, and not charging, the tier is [PowerTier.CRITICAL]. */
    val criticalBelowPercent: Int = DEFAULT_CRITICAL_BELOW_PERCENT,
    /** The system battery saver also means [PowerTier.SAVER]. */
    val followSystemSaver: Boolean = true,
    /** Location reminders stop asking for fixes in [PowerTier.CRITICAL] until the battery recovers. */
    val pauseRemindersWhenCritical: Boolean = true,
) {
    init {
        require(saverBelowPercent in 0..100) { "power saverBelowPercent must be between 0 and 100" }
        require(criticalBelowPercent in 0..100) { "power criticalBelowPercent must be between 0 and 100" }
        require(criticalBelowPercent <= saverBelowPercent) {
            "power criticalBelowPercent must not be above saverBelowPercent"
        }
    }

    public companion object {
        public const val DEFAULT_SAVER_BELOW_PERCENT: Int = 30
        public const val DEFAULT_CRITICAL_BELOW_PERCENT: Int = 10
    }
}
