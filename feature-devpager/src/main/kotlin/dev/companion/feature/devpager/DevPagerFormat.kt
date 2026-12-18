package dev.companion.feature.devpager

import dev.companion.domain.model.CheckRun
import dev.companion.domain.model.CheckState
import java.time.Duration
import java.time.Instant

/** Plain text for the pager's labels; pure so it is unit tested on the JVM. */
internal object DevPagerFormat {
    private const val MINUTES_PER_HOUR = 60L
    private const val HOURS_PER_DAY = 24L

    /** "just now", "5 min ago", "3 h ago", "2 d ago". */
    fun ago(then: Instant, now: Instant): String {
        val minutes = Duration.between(then, now).toMinutes().coerceAtLeast(0)
        return when {
            minutes < 1 -> "just now"
            minutes < MINUTES_PER_HOUR -> "$minutes min ago"
            minutes < MINUTES_PER_HOUR * HOURS_PER_DAY -> "${minutes / MINUTES_PER_HOUR} h ago"
            else -> "${minutes / (MINUTES_PER_HOUR * HOURS_PER_DAY)} d ago"
        }
    }

    /** One glyph per state, readable without colour. */
    fun symbol(state: CheckState): String = when (state) {
        CheckState.FAILED -> "✕"
        CheckState.PENDING -> "◌"
        CheckState.PASSED -> "✓"
        CheckState.NEUTRAL -> "–"
    }

    /** "2 failing · 1 running · 5 passed", leaving out zero counts. */
    fun summary(checks: List<CheckRun>): String {
        if (checks.isEmpty()) return "No checks"
        val counts = checks.groupingBy { it.state }.eachCount()
        return listOfNotNull(
            counts[CheckState.FAILED]?.let { "$it failing" },
            counts[CheckState.PENDING]?.let { "$it running" },
            counts[CheckState.PASSED]?.let { "$it passed" },
            counts[CheckState.NEUTRAL]?.let { "$it skipped" },
        ).joinToString(" · ")
    }

    /** Failures first, then running, passed and the rest, each alphabetical. */
    fun ordered(checks: List<CheckRun>): List<CheckRun> = checks.sortedWith(
        compareBy<CheckRun> {
            when (it.state) {
                CheckState.FAILED -> 0
                CheckState.PENDING -> 1
                CheckState.PASSED -> 2
                CheckState.NEUTRAL -> 3
            }
        }.thenBy { it.name.lowercase() },
    )
}
