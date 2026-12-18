package dev.companion.data.devpager

import dev.companion.domain.fake.FakeCodeHostTokenStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.CheckKind
import dev.companion.domain.model.CheckRun
import dev.companion.domain.model.CheckState
import dev.companion.domain.model.CodeHostError
import dev.companion.domain.model.CodeHostResult
import dev.companion.domain.model.CodeHostToken
import dev.companion.domain.model.DevPagerSettings
import dev.companion.domain.model.FailureDetails
import dev.companion.domain.model.PullRequest
import dev.companion.domain.model.RepoRef
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.net.InetAddress
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GitHubCodeHostTest {
    private val repo = RepoRef("octo", "app")
    private val token = CodeHostToken("github_pat_test")
    private lateinit var server: MockWebServer
    private lateinit var host: GitHubCodeHost
    private val tokens = FakeCodeHostTokenStore(token)

    /** Path (with query) to response; anything else is a 404. */
    private val routes = ConcurrentHashMap<String, () -> MockResponse>()
    private val requests = mutableListOf<RecordedRequest>()

    private val pulls =
        """
        [
          { "number": 7, "title": "Fix login", "draft": false, "html_url": "https://github.example/octo/app/pull/7",
            "updated_at": "2026-12-18T08:00:00Z", "user": { "login": "dev" },
            "head": { "ref": "claude/fix-login", "sha": "aaa" }, "extra": { "ignored": true } },
          { "number": 8, "title": "WIP", "draft": true, "html_url": "https://github.example/octo/app/pull/8",
            "updated_at": "2026-12-17T08:00:00Z", "user": { "login": "dev" }, "head": { "ref": "wip", "sha": "bbb" } }
        ]
        """.trimIndent()

    private val checkRuns =
        """
        { "total_count": 2, "check_runs": [
          { "id": 101, "name": "test", "status": "completed", "conclusion": "failure",
            "app": { "slug": "github-actions" }, "output": { "title": "2 failed", "summary": "LoginTest" } },
          { "id": 102, "name": "lint", "status": "in_progress", "conclusion": null, "app": { "slug": "other" } }
        ] }
        """.trimIndent()

    private val status =
        """{ "state": "success", "statuses": [ { "id": 5, "context": "deploy", "state": "success", "description": "Ready" } ] }"""

    @BeforeEach
    fun setUp() {
        val localhost = InetAddress.getByName("localhost").canonicalHostName
        val certificate = HeldCertificate.Builder().addSubjectAlternativeName(localhost).build()
        serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false) }
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    synchronized(requests) { requests += request }
                    return routes[request.path]?.invoke() ?: MockResponse().setResponseCode(404)
                }
            }
        server.start()
        val http =
            GitHubHttp(
                OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build(),
                maxBodyBytes = 64 * 1024,
            )
        val settings =
            FakeSettingsRepository(
                testSettings(devPager = DevPagerSettings(apiBaseUrl = server.url("/api/v3").toString())),
            )
        host = GitHubCodeHost(settings, tokens, http, Dispatchers.Unconfined)
    }

    @AfterEach
    fun tearDown() {
        server.shutdown()
    }

    private fun json(body: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(body)

    private fun routeHappyPath() {
        routes["/api/v3/repos/octo/app/pulls?state=open&sort=updated&direction=desc&per_page=5"] = { json(pulls) }
        routes["/api/v3/repos/octo/app/commits/aaa/check-runs?filter=latest&per_page=100"] = { json(checkRuns) }
        routes["/api/v3/repos/octo/app/commits/aaa/status?per_page=100"] = { json(status) }
        routes["/api/v3/repos/octo/app/commits/bbb/check-runs?filter=latest&per_page=100"] = {
            json("""{ "check_runs": [] }""")
        }
        routes["/api/v3/repos/octo/app/commits/bbb/status?per_page=100"] = { json("""{ "statuses": [] }""") }
    }

    @Test
    fun `lists pull requests with check runs and statuses`() = runTest {
        routeHappyPath()

        val listed = host.openPullRequests(repo, limit = 5, includeDrafts = true)

        val prs = assertIs<CodeHostResult.Ok<List<PullRequest>>>(listed).value
        assertEquals(2, prs.size)
        val first = prs.first()
        assertEquals(7, first.number)
        assertEquals("claude/fix-login", first.headBranch)
        assertEquals("dev", first.author)
        assertEquals(Instant.parse("2026-12-18T08:00:00Z"), first.updatedAt)
        assertEquals(
            listOf(
                CheckRun(101, "test", CheckState.FAILED, CheckKind.CHECK_RUN, "failure", "2 failed: LoginTest", true),
                CheckRun(102, "lint", CheckState.PENDING, CheckKind.CHECK_RUN, "in_progress", null, false),
                CheckRun(5, "deploy", CheckState.PASSED, CheckKind.STATUS, "success", "Ready", false),
            ),
            first.checks,
        )
        assertEquals(CheckState.FAILED, first.overall)
        val sent = requests.first()
        assertEquals("Bearer github_pat_test", sent.getHeader("Authorization"))
        assertEquals(DevPagerSettings.DEFAULT_API_VERSION, sent.getHeader("X-GitHub-Api-Version"))
        assertEquals("application/vnd.github+json", sent.getHeader("Accept"))
    }

    @Test
    fun `drafts are left out on request and the page asks for headroom`() = runTest {
        routeHappyPath()
        routes["/api/v3/repos/octo/app/pulls?state=open&sort=updated&direction=desc&per_page=6"] = { json(pulls) }

        val listed =
            assertIs<CodeHostResult.Ok<List<PullRequest>>>(host.openPullRequests(repo, 2, includeDrafts = false))

        assertEquals(listOf(7), listed.value.map { it.number })
    }

    @Test
    fun `without a token nothing is sent`() = runTest {
        tokens.token = null

        assertEquals(CodeHostResult.Failed(CodeHostError.NOT_CONFIGURED), host.openPullRequests(repo, 5, true))
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `maps http failures to typed errors`() = runTest {
        val path = "/api/v3/repos/octo/app/pulls?state=open&sort=updated&direction=desc&per_page=5"
        val cases =
            listOf(
                MockResponse().setResponseCode(401) to CodeHostError.UNAUTHORIZED,
                MockResponse().setResponseCode(403).setHeader("x-ratelimit-remaining", "0") to
                    CodeHostError.RATE_LIMITED,
                MockResponse().setResponseCode(429) to CodeHostError.RATE_LIMITED,
                MockResponse().setResponseCode(403) to CodeHostError.FORBIDDEN,
                MockResponse().setResponseCode(404) to CodeHostError.NOT_FOUND,
                MockResponse().setResponseCode(500) to CodeHostError.NETWORK,
                MockResponse().setResponseCode(400) to CodeHostError.INVALID_DATA,
                json("<html>not json</html>") to CodeHostError.INVALID_DATA,
                json("x".repeat(70 * 1024)) to CodeHostError.INVALID_DATA,
            )
        for ((response, expected) in cases) {
            routes[path] = { response }
            assertEquals(CodeHostResult.Failed(expected), host.openPullRequests(repo, 5, true), "for $expected")
        }
    }

    @Test
    fun `a token without the commit statuses permission still shows check runs`() = runTest {
        routeHappyPath()
        routes["/api/v3/repos/octo/app/commits/aaa/status?per_page=100"] = { MockResponse().setResponseCode(403) }

        val prs = assertIs<CodeHostResult.Ok<List<PullRequest>>>(host.openPullRequests(repo, 5, true)).value

        assertEquals(listOf("test", "lint"), prs.first().checks.map { it.name })
    }

    @Test
    fun `a token without the checks permission fails the repo`() = runTest {
        routeHappyPath()
        routes["/api/v3/repos/octo/app/commits/aaa/check-runs?filter=latest&per_page=100"] = {
            MockResponse().setResponseCode(403)
        }

        assertEquals(CodeHostResult.Failed(CodeHostError.FORBIDDEN), host.openPullRequests(repo, 5, true))
    }

    @Test
    fun `revalidates with the etag and reuses the cached body`() = runTest {
        routeHappyPath()
        val path = "/api/v3/repos/octo/app/pulls?state=open&sort=updated&direction=desc&per_page=5"
        routes[path] = { json(pulls).setHeader("ETag", "\"v1\"") }
        host.openPullRequests(repo, 5, true)
        routes[path] = { MockResponse().setResponseCode(304) }

        val again = assertIs<CodeHostResult.Ok<List<PullRequest>>>(host.openPullRequests(repo, 5, true))

        assertEquals(2, again.value.size)
        val revalidation = requests.last { it.path == path }
        assertEquals("\"v1\"", revalidation.getHeader("If-None-Match"))
    }

    @Test
    fun `failure details read annotations and the log tail without sending the token to storage`() = runTest {
        val storage = MockWebServer()
        storage.useHttps(serverTlsForTest(), false)
        storage.enqueue(MockResponse().setBody(log(200)))
        storage.start()
        try {
            routes["/api/v3/repos/octo/app/check-runs/101/annotations?per_page=50"] = {
                json(
                    """[ { "path": "src/Login.kt", "start_line": 12, "annotation_level": "failure",
                    "title": "LoginTest", "message": "expected <2>" } ]""",
                )
            }
            routes["/api/v3/repos/octo/app/actions/jobs/101/logs"] = {
                MockResponse().setResponseCode(302).setHeader("Location", storage.url("/blob?sig=1"))
            }
            val check = CheckRun(101, "test", CheckState.FAILED, conclusion = "failure", actionsJob = true)

            val details = assertIs<CodeHostResult.Ok<FailureDetails>>(host.failureDetails(repo, check, 3)).value

            assertEquals("src/Login.kt", details.annotations.single().path)
            assertEquals(12, details.annotations.single().line)
            assertEquals("LoginTest: expected <2>", details.annotations.single().message)
            assertEquals(
                "##[error]boom\n...\nline 197\nline 198\nline 199",
                details.logTail?.substringAfter("lines:\n"),
            )
            assertTrue(details.unavailable.isEmpty())
            assertNull(storage.takeRequest().getHeader("Authorization"))
        } finally {
            storage.shutdown()
        }
    }

    @Test
    fun `missing log permission is reported, not fatal`() = runTest {
        routes["/api/v3/repos/octo/app/check-runs/101/annotations?per_page=50"] = { json("[]") }
        routes["/api/v3/repos/octo/app/actions/jobs/101/logs"] = { MockResponse().setResponseCode(403) }
        val check = CheckRun(101, "test", CheckState.FAILED, actionsJob = true)

        val result = host.failureDetails(repo, check, logTailLines = 10)

        val details = assertIs<CodeHostResult.Ok<FailureDetails>>(result).value
        assertEquals(listOf("job log (forbidden)"), details.unavailable)
        assertNull(details.logTail)
    }

    @Test
    fun `no log is fetched for other apps or when lines are zero`() = runTest {
        routes["/api/v3/repos/octo/app/check-runs/101/annotations?per_page=50"] = { json("[]") }

        host.failureDetails(repo, CheckRun(101, "test", CheckState.FAILED, actionsJob = false), 10)
        host.failureDetails(repo, CheckRun(101, "test", CheckState.FAILED, actionsJob = true), 0)

        assertTrue(requests.none { it.path.orEmpty().contains("/logs") })
    }

    private fun log(lines: Int): String = buildString {
        for (i in 0 until lines) {
            append("2026-12-18T08:00:00.0000000Z ")
            if (i == 50) append("##[error]boom") else append("\u001B[32mline $i\u001B[0m")
            append('\n')
        }
    }

    private lateinit var serverTls: HandshakeCertificates

    private fun serverTlsForTest() = serverTls.sslSocketFactory()
}
