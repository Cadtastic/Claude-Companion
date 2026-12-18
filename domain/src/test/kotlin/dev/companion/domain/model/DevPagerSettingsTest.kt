package dev.companion.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DevPagerSettingsTest {
    @Test
    fun `parses repos in the usual spellings`() {
        val expected = RepoRef("octo", "my.app")
        assertEquals(expected, RepoRef.parse(" octo/my.app "))
        assertEquals(expected, RepoRef.parse("https://github.com/octo/my.app.git"))
        assertEquals(expected, RepoRef.parse("https://github.com/octo/my.app/"))
        assertEquals("octo/my.app", expected.toString())
    }

    @Test
    fun `rejects names that could escape the API path`() {
        listOf("octo", "octo/app/extra", "../x", "octo/..", "oc to/app", "octo/a?b", "-octo/app").forEach {
            assertFailsWith<IllegalArgumentException>(it) { RepoRef.parse(it) }
        }
    }

    @Test
    fun `requires https and sane limits`() {
        assertFailsWith<IllegalArgumentException> { DevPagerSettings(apiBaseUrl = "http://api.github.com") }
        assertFailsWith<IllegalArgumentException> { DevPagerSettings(maxPullRequestsPerRepo = 0) }
        assertFailsWith<IllegalArgumentException> { DevPagerSettings(refreshMinutes = 0) }
        assertFailsWith<IllegalArgumentException> {
            DevPagerSettings(repos = listOf(RepoRef("a", "b"), RepoRef("a", "b")))
        }
        assertFailsWith<IllegalArgumentException> { DevAskSettings(logTailLines = 401) }
    }

    @Test
    fun `session branches match by prefix`() {
        val settings = DevPagerSettings()
        assertTrue(settings.isSessionBranch("claude/fix-login"))
        assertFalse(settings.isSessionBranch("feature/claude"))
    }

    @Test
    fun `tokens never print`() {
        assertEquals("CodeHostToken(<hidden>)", CodeHostToken("github_pat_secret").toString())
        assertFailsWith<IllegalArgumentException> { CodeHostToken("two words") }
    }

    @Test
    fun `overall check state prefers failures`() {
        fun pr(vararg states: CheckState) = PullRequest(
            RepoRef("a", "b"), 1, "t", "u", "h", "s", false, "https://x", java.time.Instant.EPOCH,
            states.mapIndexed { i, s -> CheckRun(i.toLong(), "c$i", s) },
        )
        assertEquals(CheckState.FAILED, pr(CheckState.PASSED, CheckState.FAILED, CheckState.PENDING).overall)
        assertEquals(CheckState.PENDING, pr(CheckState.PASSED, CheckState.PENDING).overall)
        assertEquals(CheckState.PASSED, pr(CheckState.PASSED, CheckState.NEUTRAL).overall)
        assertEquals(CheckState.NEUTRAL, pr().overall)
    }
}
