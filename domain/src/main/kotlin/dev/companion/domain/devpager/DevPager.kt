package dev.companion.domain.devpager

import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.CheckRun
import dev.companion.domain.model.CheckState
import dev.companion.domain.model.CodeHostError
import dev.companion.domain.model.CodeHostResult
import dev.companion.domain.model.DevPagerSettings
import dev.companion.domain.model.FailureDetails
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.PullRequest
import dev.companion.domain.model.RepoRef
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.StopReason
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.CodeHost
import dev.companion.domain.port.LinkOpener
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.hasKey
import dev.companion.domain.speech.Dictation
import dev.companion.domain.speech.DictationResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant

/**
 * The dev pager (F8, ADR-0015): open pull requests and their CI checks as
 * wheel-scrolled cards, and a spoken question to Claude about the focused one.
 *
 * | Input | Command |
 * |-------|---------|
 * | Wheel up / down | Previous / next card; scrolls the answer while one is shown |
 * | Hold PTT, speak, release | Ask about the focused card (a tap asks the default question) |
 * | Wheel press | Dismiss the answer, or leave the pager ([DevPagerCommand.EXIT]) |
 *
 * Refreshes and input handling run only inside [run], so nothing polls the
 * code host while the pager is not on screen. Run it, and call the public
 * functions, on one thread (such as the main thread's `viewModelScope`).
 */
public class DevPager(
    private val settings: SettingsRepository,
    private val codeHost: CodeHost,
    private val dictation: Dictation,
    private val askAboutCheck: AskAboutCheck,
    private val links: LinkOpener,
    private val apiKey: ApiKeyStatus,
    private val clock: () -> Instant,
) {
    private val mutableState = MutableStateFlow(DevPagerState())
    public val state: StateFlow<DevPagerState> = mutableState.asStateFlow()

    private val mutableCommands = MutableSharedFlow<DevPagerCommand>(extraBufferCapacity = 8)
    public val commands: SharedFlow<DevPagerCommand> = mutableCommands.asSharedFlow()

    private val mutableScroll = MutableSharedFlow<Int>(extraBufferCapacity = 8)

    /** +1 to scroll the answer down one step, -1 to scroll it up. */
    public val scrollRequests: SharedFlow<Int> = mutableScroll.asSharedFlow()

    // Conflated: presses during a refresh collapse into one follow-up.
    private val refreshRequests = Channel<Unit>(Channel.CONFLATED)

    private var scope: CoroutineScope? = null
    private var askJob: Job? = null
    private var release: CompletableDeferred<Unit>? = null

    /**
     * Runs until cancelled. Bind it to the lifetime of the visible pager screen.
     * [events] must be hot (like `HardwareInput.events`).
     */
    public suspend fun run(events: Flow<HardwareEvent>): Unit = coroutineScope {
        scope = this
        // A touch refresh from an earlier visit must not cause a second fetch now.
        while (refreshRequests.tryReceive().isSuccess) Unit
        try {
            launch { apiKey.hasKey.collect { hasKey -> mutableState.update { it.copy(canAsk = hasKey) } } }
            launch {
                settings.settings
                    .map { it.devPager }
                    .distinctUntilChanged()
                    .collectLatest { config ->
                        mutableState.update { it.copy(repos = config.repos) }
                        if (config.repos.isEmpty()) {
                            mutableState.update {
                                it.copy(cards = emptyList(), failures = emptyList(), loading = false)
                            }
                            return@collectLatest
                        }
                        while (true) {
                            refresh(config)
                            // Wait for the next period, or a refresh asked for by touch.
                            withTimeoutOrNull(config.refreshMinutes * MINUTE_MS) { refreshRequests.receive() }
                        }
                    }
            }
            events.collect(::onEvent)
        } finally {
            // Leaving the screen abandons a question in progress; the answer would have nowhere to show.
            release?.complete(Unit)
            askJob?.cancel()
            askJob = null
            scope = null
            mutableState.update {
                it.copy(ask = AskState.Idle, askCardKey = null, loading = false, notice = null)
            }
        }
    }

    /** Refreshes now, for a touch on the refresh button. */
    public fun refresh() {
        refreshRequests.trySend(Unit)
    }

    /** Moves the focus by [step] cards, for touch swipes. */
    public fun moveFocus(step: Int) {
        mutableState.update {
            if (it.cards.isEmpty()) {
                it
            } else {
                it.copy(focusedIndex = (it.focusedIndex + step).coerceIn(0, it.cards.size - 1), notice = null)
            }
        }
    }

    /** Opens the focused pull request in the browser. */
    public suspend fun openFocused() {
        val card = mutableState.value.focusedCard ?: return
        val opened =
            try {
                links.open(card.pullRequest.url)
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                false
            }
        mutableState.update { it.copy(notice = if (opened) null else DevNotice.BROWSER_MISSING) }
    }

    /** Clears the answer panel. A streaming answer is cancelled. */
    public fun dismissAnswer() {
        val ask = mutableState.value.ask
        if (ask is AskState.Idle || ask is AskState.Listening) return
        askJob?.cancel()
        askJob = null
        mutableState.update { it.copy(ask = AskState.Idle, askCardKey = null) }
    }

    private fun onEvent(event: HardwareEvent) {
        val ask = mutableState.value.ask
        val showingAnswer = ask is AskState.Answering || ask is AskState.Answered || ask is AskState.Failed
        when (event) {
            HardwareEvent.PttDown -> startAsk()
            HardwareEvent.PttUp -> release?.complete(Unit)
            HardwareEvent.WheelUp -> if (showingAnswer) {
                mutableScroll.tryEmit(-1)
            } else if (ask ==
                AskState.Idle
            ) {
                moveFocus(-1)
            }
            HardwareEvent.WheelDown -> if (showingAnswer) {
                mutableScroll.tryEmit(1)
            } else if (ask ==
                AskState.Idle
            ) {
                moveFocus(1)
            }
            HardwareEvent.WheelPress ->
                when (ask) {
                    AskState.Idle -> mutableCommands.tryEmit(DevPagerCommand.EXIT)
                    else -> dismissAnswer()
                }
            // Long and double presses are part of the same hold-to-ask gesture.
            else -> Unit
        }
    }

    /** PTT down: listen for a question about the focused card. A new press replaces any earlier question. */
    private fun startAsk() {
        val runScope = scope ?: return
        if (!mutableState.value.canAsk) return
        val card = mutableState.value.focusedCard ?: return
        release?.complete(Unit)
        askJob?.cancel()
        val released = CompletableDeferred<Unit>()
        release = released
        mutableState.update { it.copy(ask = AskState.Listening(""), askCardKey = card.key, notice = null) }
        askJob = runScope.launch { ask(card.pullRequest, released) }
    }

    private suspend fun ask(pr: PullRequest, released: CompletableDeferred<Unit>) {
        val config = settings.settings.first().devPager.ask
        val recorded =
            try {
                dictation.record(
                    maxListenMs = config.maxListenMs,
                    awaitRelease = { released.await() },
                    onProgress = { text -> setAsk(AskState.Listening(text)) },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                DictationResult.Failed(SpeechError.Engine(e.javaClass.simpleName))
            }
        val question =
            when (recorded) {
                is DictationResult.Heard -> recorded.transcript.trim().ifEmpty { config.defaultQuestion }
                // Without speech input a tap still asks the default question.
                is DictationResult.Failed ->
                    if (recorded.error == SpeechError.Disabled) {
                        config.defaultQuestion
                    } else {
                        return setAsk(AskState.Failed(null, AskFailure.Speech(recorded.error)))
                    }
            }
        setAsk(AskState.Gathering(question))
        val logLines = if (config.includeLogTail) config.logTailLines else 0
        val details = pr.firstFailure?.let { failing -> details(pr.repo, failing, logLines) }
        answer(CheckQuestion(pr, question, details))
    }

    private suspend fun details(repo: RepoRef, failing: CheckRun, logLines: Int): FailureDetails {
        val result =
            try {
                withTimeoutOrNull(DETAILS_TIMEOUT_MS) { codeHost.failureDetails(repo, failing, logLines) }
            } catch (e: CancellationException) {
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught") e: Exception,
            ) {
                CodeHostResult.Failed(CodeHostError.INVALID_DATA)
            }
        // Missing details never block the question: Claude still sees the check names and summaries.
        return when (result) {
            is CodeHostResult.Ok -> result.value
            is CodeHostResult.Failed -> FailureDetails(unavailable = listOf("check details (${result.error.label()})"))
            null -> FailureDetails(unavailable = listOf("check details (timed out)"))
        }
    }

    private suspend fun answer(question: CheckQuestion) {
        val text = StringBuilder()
        var outcome: AskState? = null
        try {
            askAboutCheck(question).collect { delta ->
                when (delta) {
                    is ChatDelta.Text -> {
                        text.append(delta.text)
                        setAsk(AskState.Answering(question.question, text.toString()))
                    }
                    is ChatDelta.Completed ->
                        outcome =
                            text.toString().trim().takeIf { it.isNotEmpty() }?.let {
                                AskState.Answered(question.question, it, delta.stopReason == StopReason.MAX_TOKENS)
                            } ?: AskState.Failed(question.question, AskFailure.Empty)
                    is ChatDelta.Refused ->
                        outcome =
                            AskState.Failed(question.question, AskFailure.Refused, text.partial())
                    is ChatDelta.Failed ->
                        outcome = AskState.Failed(question.question, AskFailure.Llm(delta.error), text.partial())
                    is ChatDelta.ToolActivity -> Unit // the dev pager offers no tools
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (
            @Suppress("TooGenericExceptionCaught") e: Exception,
        ) {
            outcome =
                AskState.Failed(
                    question.question,
                    AskFailure.Llm(LlmError.Unknown(e.javaClass.simpleName)),
                    text.partial(),
                )
        }
        setAsk(outcome ?: AskState.Failed(question.question, AskFailure.Empty, text.partial()))
    }

    private fun StringBuilder.partial(): String? = toString().trim().takeIf { it.isNotEmpty() }

    private fun setAsk(ask: AskState) {
        mutableState.update { it.copy(ask = ask) }
    }

    private suspend fun refresh(config: DevPagerSettings) {
        mutableState.update { it.copy(loading = true) }
        val results =
            coroutineScope {
                config.repos
                    .map { repo -> async { repo to fetch(repo, config) } }
                    .awaitAll()
            }
        val previous = mutableState.value
        val cards = mutableListOf<DevCard>()
        val failures = mutableListOf<RepoFailure>()
        for ((repo, result) in results) {
            when (result) {
                is CodeHostResult.Ok ->
                    result.value.mapTo(cards) { DevCard(it, config.isSessionBranch(it.headBranch)) }
                is CodeHostResult.Failed -> {
                    failures += RepoFailure(repo, result.error)
                    // Keep what was last seen of this repository rather than blanking it.
                    previous.cards.filterTo(cards) { it.pullRequest.repo == repo }
                }
            }
        }
        val sorted = cards.sortedWith(CARD_ORDER)
        val focusKey = previous.focusedCard?.key
        val focus = sorted.indexOfFirst { it.key == focusKey }.takeIf { it >= 0 } ?: previous.focusedIndex
        val anySuccess = results.any { it.second is CodeHostResult.Ok }
        mutableState.update {
            it.copy(
                cards = sorted,
                focusedIndex = focus.coerceIn(0, (sorted.size - 1).coerceAtLeast(0)),
                failures = failures,
                loading = false,
                refreshedAt = if (anySuccess) clock() else it.refreshedAt,
            )
        }
    }

    private suspend fun fetch(repo: RepoRef, config: DevPagerSettings): CodeHostResult<List<PullRequest>> = try {
        codeHost.openPullRequests(repo, config.maxPullRequestsPerRepo, config.includeDrafts)
    } catch (e: CancellationException) {
        throw e
    } catch (
        @Suppress("TooGenericExceptionCaught") e: Exception,
    ) {
        // Adapters return typed failures; anything else must not take the pager down.
        CodeHostResult.Failed(CodeHostError.INVALID_DATA)
    }

    public companion object {
        private const val MINUTE_MS = 60_000L
        internal const val DETAILS_TIMEOUT_MS = 30_000L

        private fun CheckState.rank(): Int = when (this) {
            CheckState.FAILED -> 0
            CheckState.PENDING -> 1
            CheckState.PASSED -> 2
            CheckState.NEUTRAL -> 3
        }

        private val CARD_ORDER: Comparator<DevCard> =
            compareBy<DevCard> { it.pullRequest.overall.rank() }
                .thenByDescending { it.pullRequest.updatedAt }
                .thenBy { it.key }

        private fun CodeHostError.label(): String = name.lowercase().replace('_', ' ')
    }
}
