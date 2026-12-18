package dev.companion.feature.devpager

import dev.companion.domain.model.CheckRun
import dev.companion.domain.model.CheckState
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class DevPagerFormatTest {
    private val now = Instant.parse("2026-12-18T12:00:00Z")

    @Test
    fun `relative times`() {
        assertEquals("just now", DevPagerFormat.ago(now.minusSeconds(30), now))
        assertEquals("5 min ago", DevPagerFormat.ago(now.minusSeconds(300), now))
        assertEquals("3 h ago", DevPagerFormat.ago(now.minusSeconds(3 * 3600 + 59), now))
        assertEquals("2 d ago", DevPagerFormat.ago(now.minusSeconds(2 * 86_400), now))
        assertEquals("just now", DevPagerFormat.ago(now.plusSeconds(60), now))
    }

    @Test
    fun `summarises and orders checks`() {
        val checks =
            listOf(
                CheckRun(1, "build", CheckState.PASSED),
                CheckRun(2, "Test", CheckState.FAILED),
                CheckRun(3, "lint", CheckState.PENDING),
                CheckRun(4, "api", CheckState.FAILED),
            )
        assertEquals("2 failing · 1 running · 1 passed", DevPagerFormat.summary(checks))
        assertEquals(listOf("api", "Test", "lint", "build"), DevPagerFormat.ordered(checks).map { it.name })
        assertEquals("No checks", DevPagerFormat.summary(emptyList()))
    }
}
