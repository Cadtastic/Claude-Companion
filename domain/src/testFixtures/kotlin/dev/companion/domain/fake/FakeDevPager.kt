package dev.companion.domain.fake

import dev.companion.domain.model.CheckRun
import dev.companion.domain.model.CodeHostResult
import dev.companion.domain.model.CodeHostToken
import dev.companion.domain.model.FailureDetails
import dev.companion.domain.model.PullRequest
import dev.companion.domain.model.RepoRef
import dev.companion.domain.port.CodeHost
import dev.companion.domain.port.CodeHostTokenStore
import dev.companion.domain.port.LinkOpener

/** Returns the scripted result per repository and records every request. */
class FakeCodeHost(
    var pulls: Map<RepoRef, CodeHostResult<List<PullRequest>>> = emptyMap(),
    var details: CodeHostResult<FailureDetails> = CodeHostResult.Ok(FailureDetails()),
) : CodeHost {
    val pullRequests: MutableList<RepoRef> = mutableListOf()
    val detailRequests: MutableList<Triple<RepoRef, CheckRun, Int>> = mutableListOf()

    override suspend fun openPullRequests(
        repo: RepoRef,
        limit: Int,
        includeDrafts: Boolean,
    ): CodeHostResult<List<PullRequest>> {
        pullRequests += repo
        return pulls[repo] ?: CodeHostResult.Ok(emptyList())
    }

    override suspend fun failureDetails(
        repo: RepoRef,
        check: CheckRun,
        logTailLines: Int,
    ): CodeHostResult<FailureDetails> {
        detailRequests += Triple(repo, check, logTailLines)
        return details
    }
}

class FakeCodeHostTokenStore(var token: CodeHostToken? = null) : CodeHostTokenStore {
    override suspend fun get(): CodeHostToken? = token

    override suspend fun set(token: CodeHostToken) {
        this.token = token
    }

    override suspend fun clear() {
        token = null
    }
}

/** Records opened URLs; returns [result]. */
class FakeLinkOpener(var result: Boolean = true) : LinkOpener {
    val opened: MutableList<String> = mutableListOf()

    override suspend fun open(url: String): Boolean {
        opened += url
        return result
    }
}
