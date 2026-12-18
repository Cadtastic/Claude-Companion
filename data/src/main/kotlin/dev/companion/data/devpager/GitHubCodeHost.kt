package dev.companion.data.devpager

import dev.companion.domain.model.CheckAnnotation
import dev.companion.domain.model.CheckKind
import dev.companion.domain.model.CheckRun
import dev.companion.domain.model.CheckState
import dev.companion.domain.model.CodeHostError
import dev.companion.domain.model.CodeHostResult
import dev.companion.domain.model.CodeHostToken
import dev.companion.domain.model.FailureDetails
import dev.companion.domain.model.PullRequest
import dev.companion.domain.model.RepoRef
import dev.companion.domain.port.CodeHost
import dev.companion.domain.port.CodeHostTokenStore
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.time.Instant
import java.time.format.DateTimeParseException

/**
 * [CodeHost] for GitHub and GitHub Enterprise Server over the REST API, with
 * a fine-grained, read-only token from [tokens] (ADR-0015).
 *
 * Per repository and refresh: one pull request list, then per pull request
 * its check runs and its commit statuses. Unchanged responses come back as
 * `304 Not Modified` and cost no rate limit.
 */
public class GitHubCodeHost(
    private val settings: SettingsRepository,
    private val tokens: CodeHostTokenStore,
    private val http: GitHubHttp = GitHubHttp(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : CodeHost {
    // A few pull requests at a time: quick on Wi-Fi, gentle on GitHub's secondary rate limits.
    private val parallel = Semaphore(MAX_PARALLEL_REQUESTS)

    override suspend fun openPullRequests(
        repo: RepoRef,
        limit: Int,
        includeDrafts: Boolean,
    ): CodeHostResult<List<PullRequest>> {
        val api =
            when (val found = api()) {
                is CodeHostResult.Failed -> return found
                is CodeHostResult.Ok -> found.value
            }
        // Drafts are filtered here, so ask for more to still fill the limit.
        val perPage = if (includeDrafts) limit else (limit * DRAFT_HEADROOM).coerceAtMost(MAX_PER_PAGE)
        val url =
            api.repo(repo)
                .addPathSegment("pulls")
                .addQueryParameter("state", "open")
                .addQueryParameter("sort", "updated")
                .addQueryParameter("direction", "desc")
                .addQueryParameter("per_page", perPage.toString())
                .build()
        val pulls =
            when (val listed = api.get(url, ListSerializer(GhPull.serializer()))) {
                is GhOutcome.Failed -> return CodeHostResult.Failed(listed.error)
                is GhOutcome.Ok -> listed.value.filter { includeDrafts || !it.draft }.take(limit)
            }
        val withChecks =
            coroutineScope {
                pulls.map { pull -> async { parallel.withPermit { api.checks(repo, pull.head.sha) } } }.awaitAll()
            }
        val result = mutableListOf<PullRequest>()
        for ((pull, checks) in pulls.zip(withChecks)) {
            when (checks) {
                is GhOutcome.Failed -> return CodeHostResult.Failed(checks.error)
                is GhOutcome.Ok -> result += pull.toPullRequest(repo, checks.value) ?: continue
            }
        }
        return CodeHostResult.Ok(result)
    }

    override suspend fun failureDetails(
        repo: RepoRef,
        check: CheckRun,
        logTailLines: Int,
    ): CodeHostResult<FailureDetails> {
        // Commit statuses carry only their description, which the card already has.
        if (check.kind != CheckKind.CHECK_RUN) return CodeHostResult.Ok(FailureDetails())
        val api =
            when (val found = api()) {
                is CodeHostResult.Failed -> return found
                is CodeHostResult.Ok -> found.value
            }
        val unavailable = mutableListOf<String>()
        val annotationsUrl =
            api.repo(repo)
                .addPathSegment("check-runs")
                .addPathSegment(check.id.toString())
                .addPathSegment("annotations")
                .addQueryParameter("per_page", MAX_ANNOTATIONS.toString())
                .build()
        val annotations =
            when (val read = api.get(annotationsUrl, ListSerializer(GhAnnotation.serializer()))) {
                is GhOutcome.Ok -> read.value.map { it.toAnnotation() }
                is GhOutcome.Failed -> {
                    if (read.error == CodeHostError.UNAUTHORIZED) return CodeHostResult.Failed(read.error)
                    unavailable += "annotations (${read.error.label()})"
                    emptyList()
                }
            }
        var logTail: String? = null
        if (logTailLines > 0 && check.actionsJob) {
            // For GitHub Actions the check run ID is the job ID.
            val logUrl =
                api.repo(repo)
                    .addPathSegments("actions/jobs")
                    .addPathSegment(check.id.toString())
                    .addPathSegment("logs")
                    .build()
            when (
                val read = withContext(io) {
                    http.stream(logUrl, api.token, api.version, LogTail(logTailLines)::read)
                }
            ) {
                is GhOutcome.Ok -> logTail = read.value.takeIf { it.isNotBlank() }
                is GhOutcome.Failed -> unavailable += "job log (${read.error.label()})"
            }
        }
        return CodeHostResult.Ok(FailureDetails(annotations, logTail, unavailable))
    }

    private suspend fun api(): CodeHostResult<Api> {
        val config = settings.settings.first().devPager
        val base =
            config.apiBaseUrl.toHttpUrlOrNull()?.takeIf { it.isHttps }
                ?: return CodeHostResult.Failed(CodeHostError.INVALID_DATA)
        val token = tokens.get() ?: return CodeHostResult.Failed(CodeHostError.NOT_CONFIGURED)
        return CodeHostResult.Ok(Api(base, token, config.apiVersion))
    }

    /** One refresh's view of the API: base URL, token and version. */
    private inner class Api(val base: HttpUrl, val token: CodeHostToken, val version: String) {
        fun repo(repo: RepoRef): HttpUrl.Builder =
            base.newBuilder().addPathSegment("repos").addPathSegment(repo.owner).addPathSegment(repo.name)

        suspend fun <T> get(url: HttpUrl, serializer: KSerializer<T>): GhOutcome<T> =
            when (val read = http.getJson(url, token, version)) {
                is GhOutcome.Failed -> read
                is GhOutcome.Ok ->
                    try {
                        GhOutcome.Ok(withContext(io) { gitHubJson.decodeFromString(serializer, read.value) })
                    } catch (_: SerializationException) {
                        GhOutcome.Failed(CodeHostError.INVALID_DATA)
                    } catch (_: IllegalArgumentException) {
                        GhOutcome.Failed(CodeHostError.INVALID_DATA)
                    }
            }

        /** Check runs plus legacy commit statuses on [sha]. */
        suspend fun checks(repo: RepoRef, sha: String): GhOutcome<List<CheckRun>> {
            val commit = repo(repo).addPathSegment("commits").addPathSegment(sha)
            val runsUrl =
                commit.build().newBuilder()
                    .addPathSegment("check-runs")
                    .addQueryParameter("filter", "latest")
                    .addQueryParameter("per_page", MAX_PER_PAGE.toString())
                    .build()
            val runs =
                when (val read = get(runsUrl, GhCheckRuns.serializer())) {
                    is GhOutcome.Ok -> read.value.checkRuns.map { it.toCheckRun() }
                    // A head commit that vanished (force-push mid-refresh) simply has no checks yet.
                    is GhOutcome.Failed -> if (read.error == CodeHostError.NOT_FOUND) emptyList() else return read
                }
            val statusUrl = commit.addPathSegment(
                "status",
            ).addQueryParameter("per_page", MAX_PER_PAGE.toString()).build()
            val statuses =
                when (val read = get(statusUrl, GhCombinedStatus.serializer())) {
                    is GhOutcome.Ok -> read.value.statuses.map { it.toCheckRun() }
                    is GhOutcome.Failed ->
                        when (read.error) {
                            // Commit statuses are optional: a token without that permission still shows check runs.
                            CodeHostError.FORBIDDEN, CodeHostError.NOT_FOUND -> emptyList()
                            else -> return read
                        }
                }
            return GhOutcome.Ok(runs + statuses)
        }
    }

    public companion object {
        private const val MAX_PER_PAGE = 100
        private const val DRAFT_HEADROOM = 3
        private const val MAX_PARALLEL_REQUESTS = 4
        private const val MAX_ANNOTATIONS = 50
        private const val MAX_SUMMARY_CHARS = 300

        private fun CodeHostError.label(): String = name.lowercase().replace('_', ' ')

        private fun GhPull.toPullRequest(repo: RepoRef, checks: List<CheckRun>): PullRequest? {
            val updated =
                try {
                    Instant.parse(updatedAt)
                } catch (_: DateTimeParseException) {
                    Instant.EPOCH
                }
            // Only web links to the code host are opened in the browser.
            if (!htmlUrl.startsWith("https://")) return null
            return PullRequest(
                repo = repo,
                number = number,
                title = title,
                author = user?.login.orEmpty(),
                headBranch = head.ref,
                headSha = head.sha,
                draft = draft,
                url = htmlUrl,
                updatedAt = updated,
                checks = checks,
            )
        }

        internal fun GhCheckRun.toCheckRun(): CheckRun = CheckRun(
            id = id,
            name = name,
            state = checkRunState(status, conclusion),
            kind = CheckKind.CHECK_RUN,
            conclusion = if (status == "completed") conclusion else status,
            summary =
            listOfNotNull(output?.title, output?.summary)
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .joinToString(": ")
                .take(MAX_SUMMARY_CHARS)
                .ifEmpty { null },
            actionsJob = app?.slug == "github-actions",
        )

        internal fun GhStatus.toCheckRun(): CheckRun = CheckRun(
            id = id,
            name = context,
            state = statusState(state),
            kind = CheckKind.STATUS,
            conclusion = state,
            summary = description?.trim()?.take(MAX_SUMMARY_CHARS)?.ifEmpty { null },
        )

        /** Check run status and conclusion as one glanceable state. */
        internal fun checkRunState(status: String, conclusion: String?): CheckState = when {
            status != "completed" -> CheckState.PENDING
            conclusion == "success" -> CheckState.PASSED
            conclusion in FAILED_CONCLUSIONS -> CheckState.FAILED
            else -> CheckState.NEUTRAL
        }

        private val FAILED_CONCLUSIONS = setOf("failure", "timed_out", "action_required", "startup_failure")

        internal fun statusState(state: String): CheckState = when (state) {
            "success" -> CheckState.PASSED
            "failure", "error" -> CheckState.FAILED
            "pending" -> CheckState.PENDING
            else -> CheckState.NEUTRAL
        }

        private fun GhAnnotation.toAnnotation(): CheckAnnotation = CheckAnnotation(
            path = path,
            line = startLine,
            level = level ?: "notice",
            message = listOfNotNull(title, message).filter { it.isNotBlank() }.joinToString(": "),
        )
    }
}
