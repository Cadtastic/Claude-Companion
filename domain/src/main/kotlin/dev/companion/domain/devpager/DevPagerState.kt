package dev.companion.domain.devpager

import dev.companion.domain.model.CodeHostError
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.PullRequest
import dev.companion.domain.model.RepoRef
import dev.companion.domain.model.SpeechError
import java.time.Instant

/** One pager card: an open pull request, marked when its branch belongs to a coding session. */
public data class DevCard(val pullRequest: PullRequest, val codingSession: Boolean) {
    public val key: String get() = pullRequest.key
}

/** A repository whose last refresh failed. Its earlier cards stay visible. */
public data class RepoFailure(val repo: RepoRef, val error: CodeHostError)

/** Why a question could not be answered. */
public sealed interface AskFailure {
    public data class Speech(val error: SpeechError) : AskFailure

    public data class Llm(val error: LlmError) : AskFailure

    /** The model declined to answer. */
    public data object Refused : AskFailure

    /** The model returned no text. */
    public data object Empty : AskFailure
}

/** The question-and-answer panel under the focused card. */
public sealed interface AskState {
    public data object Idle : AskState

    /** PTT is held; [transcript] is what was heard so far. */
    public data class Listening(val transcript: String) : AskState

    /** Reading the failing check's annotations and log before asking Claude. */
    public data class Gathering(val question: String) : AskState

    public data class Answering(val question: String, val text: String) : AskState

    /** [truncated] is true when the answer hit the token limit. */
    public data class Answered(val question: String, val text: String, val truncated: Boolean = false) : AskState

    /** [partial] keeps any text that streamed before the failure. */
    public data class Failed(val question: String?, val reason: AskFailure, val partial: String? = null) : AskState
}

/** Short-lived messages from touch actions. */
public enum class DevNotice {
    /** No browser could open the pull request. */
    BROWSER_MISSING,
}

/** Everything the dev pager screen shows (F8). */
public data class DevPagerState(
    /** Watched repositories; empty means the pager still needs setting up. */
    val repos: List<RepoRef> = emptyList(),
    /** Failing first, then pending, passed and the rest; newest first within each. */
    val cards: List<DevCard> = emptyList(),
    val focusedIndex: Int = 0,
    val loading: Boolean = false,
    val failures: List<RepoFailure> = emptyList(),
    /** When a refresh last succeeded for at least one repository. */
    val refreshedAt: Instant? = null,
    val ask: AskState = AskState.Idle,
    /** The card [ask] is about. */
    val askCardKey: String? = null,
    val notice: DevNotice? = null,
    /** Questions go to Claude, so they need an API key (ADR-0030). The cards work without one. */
    val canAsk: Boolean = true,
) {
    public val focusedCard: DevCard? get() = cards.getOrNull(focusedIndex)

    /** No token is stored on the device yet. */
    public val needsToken: Boolean get() = failures.any { it.error == CodeHostError.NOT_CONFIGURED }
}

/** Navigation the pager asks the app for. */
public enum class DevPagerCommand {
    /** Leave the pager and return to the walkie-talkie screen. */
    EXIT,
}
