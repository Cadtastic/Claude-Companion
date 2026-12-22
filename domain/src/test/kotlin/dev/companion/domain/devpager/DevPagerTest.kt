package dev.companion.domain.devpager

import dev.companion.domain.fake.FakeCodeHost
import dev.companion.domain.fake.FakeLinkOpener
import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.CheckRun
import dev.companion.domain.model.CheckState
import dev.companion.domain.model.CodeHostError
import dev.companion.domain.model.CodeHostResult
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.DevAskSettings
import dev.companion.domain.model.DevPagerSettings
import dev.companion.domain.model.FailureDetails
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.model.PullRequest
import dev.companion.domain.model.RepoRef
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.model.StopReason
import dev.companion.domain.speech.Dictation
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DevPagerTest {
    private val base = Instant.parse("2026-12-18T08:00:00Z")
    private val app = RepoRef("octo", "app")
    private val lib = RepoRef("octo", "lib")
    private val codeHost = FakeCodeHost()
    private val links = FakeLinkOpener()
    private val secrets = FakeSecretStore("test-key")
    private val llm = FakeLlmGateway(FakeLlmGateway.answer("The unit tests fail."))
    private val speech = FakeSpeechToText(whileListening = emptyList(), afterStop = listOf(SpeechResult.Final("why")))
    private val events = MutableSharedFlow<HardwareEvent>()
    private val commands = mutableListOf<DevPagerCommand>()

    private fun settings(repos: List<RepoRef> = listOf(app, lib), ask: DevAskSettings = DevAskSettings()) =
        FakeSettingsRepository(testSettings(devPager = DevPagerSettings(repos = repos, ask = ask)))

    private fun pr(
        repo: RepoRef,
        number: Int,
        updatedMinutes: Long,
        vararg checks: CheckRun,
        branch: String = "feature/$number",
    ) = PullRequest(
        repo = repo,
        number = number,
        title = "PR $number",
        author = "someone",
        headBranch = branch,
        headSha = "sha$number",
        draft = false,
        url = "https://example.test/$repo/pull/$number",
        updatedAt = base.plusSeconds(updatedMinutes * 60),
        checks = checks.toList(),
    )

    private val passed = CheckRun(1, "build", CheckState.PASSED, conclusion = "success")
    private val failed = CheckRun(2, "test", CheckState.FAILED, conclusion = "failure", actionsJob = true)
    private val running = CheckRun(3, "lint", CheckState.PENDING)

    private fun TestScope.start(settings: FakeSettingsRepository = settings()): DevPager {
        val pager =
            DevPager(
                settings = settings,
                codeHost = codeHost,
                dictation = Dictation(speech),
                askAboutCheck = AskAboutCheck(llm, settings),
                links = links,
                apiKey = secrets,
                clock = { base.plusMillis(testScheduler.currentTime) },
            )
        backgroundScope.launch { pager.run(events) }
        backgroundScope.launch { pager.commands.collect { commands += it } }
        runCurrent()
        return pager
    }

    private suspend fun TestScope.press(vararg sequence: HardwareEvent) {
        sequence.forEach { events.emit(it) }
        runCurrent()
    }

    private fun Message.text(): String = (content.single() as ContentPart.Text).text

    @Test
    fun `orders cards failing first, then pending, then passed, newest first within each`() = runTest {
        codeHost.pulls =
            mapOf(
                app to CodeHostResult.Ok(listOf(pr(app, 1, 10, passed), pr(app, 2, 5, failed))),
                lib to CodeHostResult.Ok(listOf(pr(lib, 3, 1, running), pr(lib, 4, 20, passed))),
            )
        val pager = start()

        val state = pager.state.value
        assertEquals(listOf("octo/app#2", "octo/lib#3", "octo/lib#4", "octo/app#1"), state.cards.map { it.key })
        assertEquals(base, state.refreshedAt)
        assertEquals(false, state.loading)
    }

    @Test
    fun `marks pull requests on session branches`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, branch = "claude/fix-login"))))
        val pager = start(settings(repos = listOf(app)))

        assertTrue(pager.state.value.cards.single().codingSession)
    }

    @Test
    fun `with no repos it shows the setup hint and never calls the code host`() = runTest {
        val pager = start(settings(repos = emptyList()))

        assertTrue(pager.state.value.repos.isEmpty())
        assertTrue(codeHost.pullRequests.isEmpty())
    }

    @Test
    fun `a failing repo keeps its earlier cards and reports the error`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, passed))))
        val pager = start(settings(repos = listOf(app)))
        codeHost.pulls = mapOf(app to CodeHostResult.Failed(CodeHostError.RATE_LIMITED))

        pager.refresh()
        runCurrent()

        assertEquals(listOf("octo/app#1"), pager.state.value.cards.map { it.key })
        assertEquals(listOf(RepoFailure(app, CodeHostError.RATE_LIMITED)), pager.state.value.failures)
    }

    @Test
    fun `reports a missing token`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Failed(CodeHostError.NOT_CONFIGURED))
        val pager = start(settings(repos = listOf(app)))

        assertTrue(pager.state.value.needsToken)
    }

    @Test
    fun `refreshes on the configured period only while running`() = runTest {
        start(settings(repos = listOf(app)))
        assertEquals(1, codeHost.pullRequests.size)

        advanceTimeBy(DevPagerSettings.DEFAULT_REFRESH_MINUTES * 60_000L + 1)
        runCurrent()

        assertEquals(2, codeHost.pullRequests.size)
    }

    @Test
    fun `wheel moves the focus and it follows the card across refreshes`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 10, passed), pr(app, 2, 5, passed))))
        val pager = start(settings(repos = listOf(app)))
        press(HardwareEvent.WheelDown)
        assertEquals("octo/app#2", pager.state.value.focusedCard?.key)

        // PR 3 arrives and sorts first; the focus stays on PR 2.
        codeHost.pulls =
            mapOf(
                app to CodeHostResult.Ok(listOf(pr(app, 3, 1, failed), pr(app, 1, 10, passed), pr(app, 2, 5, passed))),
            )
        pager.refresh()
        runCurrent()

        assertEquals("octo/app#2", pager.state.value.focusedCard?.key)
        press(HardwareEvent.WheelDown, HardwareEvent.WheelDown)
        assertEquals(2, pager.state.value.focusedIndex)
    }

    @Test
    fun `wheel press leaves when no answer is shown`() = runTest {
        start()
        press(HardwareEvent.WheelPress)

        assertEquals(listOf(DevPagerCommand.EXIT), commands)
    }

    @Test
    fun `hold PTT asks about the focused card with the failing check's details`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 7, 0, passed, failed))))
        codeHost.details = CodeHostResult.Ok(FailureDetails(logTail = "AssertionError: expected 2"))
        val pager = start(settings(repos = listOf(app)))

        press(HardwareEvent.PttDown)
        assertEquals(AskState.Listening(""), pager.state.value.ask)
        assertEquals("octo/app#7", pager.state.value.askCardKey)
        press(HardwareEvent.PttUp)

        assertEquals(AskState.Answered("why", "The unit tests fail."), pager.state.value.ask)
        val (repo, check, lines) = codeHost.detailRequests.single()
        assertEquals(app, repo)
        assertEquals(failed, check)
        assertEquals(DevAskSettings.DEFAULT_LOG_TAIL_LINES, lines)
        val prompt = llm.requests.single().messages.single().text()
        assertTrue("AssertionError: expected 2" in prompt, prompt)
        assertTrue(prompt.endsWith("Question: why"), prompt)
    }

    @Test
    fun `a tap with nothing heard asks the default question`() = runTest {
        speech.afterStop = emptyList()
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, passed))))
        val pager = start(settings(repos = listOf(app)))

        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        val ask = assertIs<AskState.Answered>(pager.state.value.ask)
        assertEquals(DevAskSettings.DEFAULT_QUESTION, ask.question)
        // Nothing failed, so no details are fetched.
        assertTrue(codeHost.detailRequests.isEmpty())
    }

    @Test
    fun `log tail is not requested when turned off`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, failed))))
        val pager = start(settings(repos = listOf(app), ask = DevAskSettings(includeLogTail = false)))

        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        assertIs<AskState.Answered>(pager.state.value.ask)
        assertEquals(0, codeHost.detailRequests.single().third)
    }

    @Test
    fun `unreadable details still ask, naming what was missing`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, failed))))
        codeHost.details = CodeHostResult.Failed(CodeHostError.FORBIDDEN)
        start(settings(repos = listOf(app)))

        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        val prompt = llm.requests.single().messages.single().text()
        assertTrue("Not available: check details (forbidden)." in prompt, prompt)
    }

    @Test
    fun `speech failures are shown and nothing is sent`() = runTest {
        speech.afterStop = listOf(SpeechResult.Error(SpeechError.MicrophonePermission))
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, failed))))
        val pager = start(settings(repos = listOf(app)))

        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        assertEquals(
            AskState.Failed(null, AskFailure.Speech(SpeechError.MicrophonePermission)),
            pager.state.value.ask,
        )
        assertTrue(llm.requests.isEmpty())
    }

    @Test
    fun `claude failures keep partial text`() = runTest {
        llm.script = listOf(ChatDelta.Text("Partly"), ChatDelta.Failed(LlmError.Network))
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, failed))))
        val pager = start(settings(repos = listOf(app)))

        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        assertEquals(AskState.Failed("why", AskFailure.Llm(LlmError.Network), "Partly"), pager.state.value.ask)
    }

    @Test
    fun `an answer cut at the token limit is marked truncated`() = runTest {
        llm.script = listOf(ChatDelta.Text("Long"), ChatDelta.Completed(StopReason.MAX_TOKENS, null))
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, failed))))
        val pager = start(settings(repos = listOf(app)))

        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        assertEquals(AskState.Answered("why", "Long", truncated = true), pager.state.value.ask)
    }

    @Test
    fun `while an answer shows the wheel scrolls it and a press dismisses it`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, failed), pr(app, 2, 0, passed))))
        val pager = start(settings(repos = listOf(app)))
        val scrolls = mutableListOf<Int>()
        backgroundScope.launch { pager.scrollRequests.collect { scrolls += it } }
        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        press(HardwareEvent.WheelDown, HardwareEvent.WheelUp)
        assertEquals(listOf(1, -1), scrolls)
        assertEquals(0, pager.state.value.focusedIndex)

        press(HardwareEvent.WheelPress)
        assertEquals(AskState.Idle, pager.state.value.ask)
        assertNull(pager.state.value.askCardKey)
        assertTrue(commands.isEmpty())
    }

    @Test
    fun `PTT does nothing without a card`() = runTest {
        val pager = start(settings(repos = listOf(app)))

        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        assertEquals(AskState.Idle, pager.state.value.ask)
        assertEquals(0, speech.sessions)
    }

    @Test
    fun `opens the focused pull request and reports a missing browser`() = runTest {
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 0, passed))))
        val pager = start(settings(repos = listOf(app)))
        links.result = false

        pager.openFocused()

        assertEquals(listOf("https://example.test/octo/app/pull/1"), links.opened)
        assertEquals(DevNotice.BROWSER_MISSING, pager.state.value.notice)
    }

    @Test
    fun `without an api key the cards work and PTT asks nothing`() = runTest {
        secrets.skipApiKey()
        codeHost.pulls = mapOf(app to CodeHostResult.Ok(listOf(pr(app, 1, 10, failed))))
        val pager = start(settings(repos = listOf(app)))

        press(HardwareEvent.PttDown, HardwareEvent.PttUp)

        assertEquals(false, pager.state.value.canAsk)
        assertEquals(1, pager.state.value.cards.size)
        assertEquals(AskState.Idle, pager.state.value.ask)
        assertEquals(0, speech.sessions)
        assertTrue(llm.requests.isEmpty())
    }
}
