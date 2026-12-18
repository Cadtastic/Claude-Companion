package dev.companion.domain.usecase

import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.FakeTextToSpeech
import dev.companion.domain.fake.FakeToolServerClient
import dev.companion.domain.fake.FakeToolServerStore
import dev.companion.domain.fake.InMemoryConversationRepositoryFake
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.McpTool
import dev.companion.domain.model.TalkPhase
import dev.companion.domain.model.ToolCall
import dev.companion.domain.model.ToolListing
import dev.companion.domain.model.ToolProgress
import dev.companion.domain.model.ToolServer
import dev.companion.domain.model.ToolSettings
import dev.companion.domain.model.ToolStage
import dev.companion.domain.tools.ToolCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WalkieTalkieToolsTest {
    private val stt = FakeSpeechToText()
    private val tts = FakeTextToSpeech()
    private val llm = FakeLlmGateway()
    private val settings = FakeSettingsRepository(testSettings(tools = ToolSettings(enabled = true)))
    private val client =
        FakeToolServerClient(
            mapOf("home" to ToolListing.Listed(listOf(McpTool("light_on", title = "Kitchen light on")))),
        )
    private val catalog =
        ToolCatalog(FakeToolServerStore(listOf(ToolServer("home", "https://home.example/mcp"))), client)

    private fun TestScope.walkieTalkie() = WalkieTalkie(
        stt,
        tts,
        AskClaude(llm, InMemoryConversationRepositoryFake(), settings, tools = catalog),
        settings,
        CoroutineScope(StandardTestDispatcher(testScheduler)),
    )

    private fun TestScope.askForTool(talk: WalkieTalkie) {
        llm.queue += FakeLlmGateway.toolUse(ToolCall("tu1", "home__light_on", """{"room":"kitchen"}"""))
        llm.queue += FakeLlmGateway.answer("The light is on.")
        talk.pttDown()
        runCurrent()
        talk.pttUp()
        runCurrent()
    }

    @Test
    fun `a PTT press during a confirmation allows the tool and does not start listening`() = runTest {
        val talk = walkieTalkie()
        askForTool(talk)

        assertEquals(TalkPhase.CONFIRMING, talk.state.value.phase)
        assertEquals("Kitchen light on", talk.state.value.approval?.title)
        assertTrue(talk.isConfirming)

        advanceTimeBy(WalkieTalkie.MIN_SHOW_MILLIS + 1)
        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(1, client.calls.size)
        assertEquals(TalkPhase.IDLE, talk.state.value.phase)
        assertNull(talk.state.value.approval)
        assertEquals("The light is on.", talk.state.value.answer)
        assertEquals(ToolProgress("Kitchen light on", ToolStage.DONE), talk.state.value.tool)
        assertEquals(
            "Allow Kitchen light on, from home, room kitchen? Press to allow, or turn the wheel to skip.",
            tts.spoken.first(),
        )
        // The press answered the question; it did not start a second exchange.
        assertEquals(2, llm.requests.size)
    }

    @Test
    fun `answering no skips the tool`() = runTest {
        val talk = walkieTalkie()
        askForTool(talk)

        assertTrue(talk.answerTool(allow = false))
        advanceUntilIdle()

        assertEquals(emptyList(), client.calls)
        assertFalse(talk.isConfirming)
        assertFalse(talk.answerTool(allow = true))
    }

    @Test
    fun `no answer before the timeout counts as no`() = runTest {
        val talk = walkieTalkie()
        askForTool(talk)

        advanceTimeBy(21_000)
        advanceUntilIdle()

        assertEquals(emptyList(), client.calls)
        assertEquals(TalkPhase.IDLE, talk.state.value.phase)
        assertNull(talk.state.value.approval)
    }

    @Test
    fun `the question is not spoken when the mode is silent`() = runTest {
        settings.settings.value = testSettings(tools = ToolSettings(enabled = true, speakConfirmations = false))
        val talk = walkieTalkie()
        askForTool(talk)

        advanceTimeBy(WalkieTalkie.MIN_SHOW_MILLIS + 1)
        assertTrue(talk.answerTool(allow = true))
        advanceUntilIdle()

        assertFalse(tts.spoken.any { it.startsWith("Allow") })
        assertEquals(1, client.calls.size)
    }

    @Test
    fun `a press before the question has been shown and spoken neither allows nor interrupts`() = runTest {
        tts.blockUntilStopped = true
        val talk = walkieTalkie()
        askForTool(talk)

        // The question is still being read: a press meant to interrupt must not approve.
        advanceTimeBy(5_000)
        talk.pttDown()
        talk.pttUp()
        runCurrent()

        assertTrue(talk.isConfirming)
        assertFalse(talk.answerTool(allow = true))
        assertEquals(emptyList(), client.calls)
        assertEquals(1, llm.requests.size)

        // Skipping is always accepted, and stops the question.
        assertTrue(talk.answerTool(allow = false))
        advanceUntilIdle()
        assertEquals(emptyList(), client.calls)
        assertFalse(talk.isConfirming)
    }

    @Test
    fun `the timeout starts only after the question has been spoken`() = runTest {
        val talk = walkieTalkie()
        askForTool(talk)

        advanceTimeBy(WalkieTalkie.MIN_SHOW_MILLIS + 19_000)
        assertTrue(talk.answerTool(allow = true))
        advanceUntilIdle()

        assertEquals(1, client.calls.size)
    }
}
