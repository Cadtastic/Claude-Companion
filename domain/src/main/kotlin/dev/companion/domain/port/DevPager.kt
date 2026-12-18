package dev.companion.domain.port

import dev.companion.domain.model.CheckRun
import dev.companion.domain.model.CodeHostResult
import dev.companion.domain.model.CodeHostToken
import dev.companion.domain.model.FailureDetails
import dev.companion.domain.model.PullRequest
import dev.companion.domain.model.RepoRef

/** Read-only access to pull requests and CI on a code host (F8, ADR-0015). */
public interface CodeHost {
    /** Open pull requests of [repo], most recently updated first, each with the checks on its head commit. */
    public suspend fun openPullRequests(
        repo: RepoRef,
        limit: Int,
        includeDrafts: Boolean,
    ): CodeHostResult<List<PullRequest>>

    /**
     * Annotations and, when [logTailLines] is above zero and the check ran on
     * GitHub Actions, the end of the job log. Never throws for expected failures.
     */
    public suspend fun failureDetails(repo: RepoRef, check: CheckRun, logTailLines: Int): CodeHostResult<FailureDetails>
}

/** Device-local, encrypted storage for the code host token. It never leaves the device except to the code host. */
public interface CodeHostTokenStore {
    public suspend fun get(): CodeHostToken?

    public suspend fun set(token: CodeHostToken)

    public suspend fun clear()
}

/** Opens a web page, for example a pull request, in the configured browser. */
public fun interface LinkOpener {
    /** Returns false when no browser could open [url]. */
    public suspend fun open(url: String): Boolean
}
