package dev.companion.domain.usecase

import dev.companion.domain.fake.FakeConnectivityMonitor
import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.FakeTextToSpeech
import dev.companion.domain.fake.InMemoryConversationRepositoryFake
import dev.companion.domain.fake.InMemoryOutbox
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.model.Mode
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.model.SpeechSettings
import dev.companion.domain.model.TalkError
import dev.companion.domain.model.TalkPhase
import dev.companion.domain.model.TalkState
import dev.companion.domain.network.OfflineQueue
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

class WalkieTalkieTest {
    private val stt = FakeSpeechToText()
    private val tts = FakeTextToSpeech()
    private val llm = FakeLlmGateway(FakeLlmGateway.answer("Hi there. How can I help?"))
    private val conversations = InMemoryConversationRepositoryFake()
    private val settings = FakeSettingsRepository()

    // A scope on the test scheduler but outside the test's own job: advanceUntilIdle runs its work,
    // and a coroutine left waiting (as on a real device) does not fail the test.
    private val outbox = InMemoryOutbox()
    private val monitor = FakeConnectivityMonitor(Connectivity.WIFI)

    private fun TestScope.walkieTalkie(queue: OfflineQueue? = null) = WalkieTalkie(
        stt,
        tts,
        AskClaude(llm, conversations, settings),
        settings,
        CoroutineScope(StandardTestDispatcher(testScheduler)),
        queue = queue,
    )

    private fun TestScope.queued() = walkieTalkie(
        OfflineQueue(outbox, monitor, settings, clock = {
            0
        }, newId = { "q" }),
    )

    @Test
    fun `offline, the question is queued without calling Claude`() = runTest {
        monitor.connectivity.value = Connectivity.OFFLINE
        val talk = queued()

        talk.pttDown("deep")
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(TalkError.Queued, talk.state.value.error)
        assertTrue(llm.requests.isEmpty())
        assertEquals(
            OutboxPayload.Question(
                WalkieTalkie.DEFAULT_CONVERSATION_ID,
                Message.user("hello"),
                "deep",
                QuestionOrigin.TALK,
            ),
            outbox.entries.value.single().payload,
        )
    }

    @Test
    fun `a request that fails for lack of a connection is queued`() = runTest {
        llm.script = listOf(ChatDelta.Failed(LlmError.Network))
        val talk = queued()

        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(TalkError.Queued, talk.state.value.error)
        assertEquals(1, outbox.entries.value.size)
    }

    @Test
    fun `a failure after part of the answer arrived is not queued`() = runTest {
        llm.script = listOf(ChatDelta.Text("Partly"), ChatDelta.Failed(LlmError.Network))
        val talk = queued()

        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(TalkError.Llm(LlmError.Network), talk.state.value.error)
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `offline with a full queue says there is no connection`() = runTest {
        monitor.connectivity.value = Connectivity.OFFLINE
        outbox.failWrites = true
        val talk = queued()

        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(TalkError.Llm(LlmError.Network), talk.state.value.error)
    }

    @Test
    fun `queued answers show only while idle and are not spoken`() = runTest {
        val talk = walkieTalkie()

        assertTrue(talk.showQueuedAnswer("earlier?", "Yes."))
        assertEquals(TalkState(transcript = "earlier?", answer = "Yes.", fromQueue = true), talk.state.value)
        assertTrue(tts.spoken.isEmpty())

        talk.pttDown()
        runCurrent()
        assertFalse(talk.showQueuedAnswer("other?", "No."))
    }

    @Test
    fun `listens while PTT is held, then asks Claude and speaks the answer`() = runTest {
        val talk = walkieTalkie()

        talk.pttDown()
        runCurrent()
        assertEquals(TalkPhase.LISTENING, talk.state.value.phase)
        assertEquals("hel", talk.state.value.transcript)
        assertEquals(emptyList(), llm.requests)

        talk.pttUp()
        advanceUntilIdle()

        val state = talk.state.value
        assertEquals(TalkPhase.IDLE, state.phase)
        assertEquals("hello", state.transcript)
        assertEquals("Hi there. How can I help?", state.answer)
        assertNull(state.error)
        assertEquals(listOf(Message.user("hello")), llm.requests.single().messages)
        assertEquals(listOf("Hi there.", "How can I help?"), tts.spoken)
        assertEquals(2, conversations.get(WalkieTalkie.DEFAULT_CONVERSATION_ID)?.messages?.size)
    }

    @Test
    fun `dismiss clears the last exchange but never one in progress`() = runTest {
        val talk = walkieTalkie()
        assertFalse(talk.dismiss())

        talk.pttDown()
        runCurrent()
        assertFalse(talk.dismiss())
        assertEquals(TalkPhase.LISTENING, talk.state.value.phase)

        talk.pttUp()
        advanceUntilIdle()
        val stopsBefore = tts.stopped
        assertTrue(talk.dismiss())
        assertEquals(TalkState(), talk.state.value)
        assertTrue(tts.stopped > stopsBefore)
        // History keeps the exchange: only the screen was cleared.
        assertEquals(2, conversations.get(WalkieTalkie.DEFAULT_CONVERSATION_ID)?.messages?.size)
    }

    @Test
    fun `joins several final segments into one question`() = runTest {
        stt.whileListening = listOf(SpeechResult.Final("what is"), SpeechResult.Partial("the"))
        stt.afterStop = listOf(SpeechResult.Final("the time"))
        val talk = walkieTalkie()

        talk.pttDown()
        runCurrent()
        assertEquals("what is the", talk.state.value.transcript)
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(listOf(Message.user("what is the time")), llm.requests.single().messages)
    }

    @Test
    fun `nothing heard is reported and nothing is sent`() = runTest {
        stt.whileListening = emptyList()
        stt.afterStop = listOf(SpeechResult.Final(""))
        val talk = walkieTalkie()

        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(TalkError.NothingHeard, talk.state.value.error)
        assertEquals(emptyList(), llm.requests)
    }

    @Test
    fun `speech errors are reported and nothing is sent`() = runTest {
        stt.whileListening = listOf(SpeechResult.Error(SpeechError.MicrophonePermission))
        stt.afterStop = emptyList()
        val talk = walkieTalkie()

        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(TalkError.Speech(SpeechError.MicrophonePermission), talk.state.value.error)
        assertEquals(emptyList(), llm.requests)
    }

    @Test
    fun `a stuck PTT stops capture after the configured limit`() = runTest {
        settings.settings.value = testSettings().copy(speech = SpeechSettings(maxListenMs = 5_000))
        val talk = walkieTalkie()

        talk.pttDown()
        advanceTimeBy(4_000)
        assertEquals(TalkPhase.LISTENING, talk.state.value.phase)
        advanceUntilIdle()

        assertEquals(TalkPhase.IDLE, talk.state.value.phase)
        assertEquals(1, llm.requests.size)
    }

    @Test
    fun `a new press interrupts speech and starts listening again`() = runTest {
        tts.blockUntilStopped = true
        val talk = walkieTalkie()
        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()
        assertEquals(TalkPhase.SPEAKING, talk.state.value.phase)

        talk.pttDown()
        runCurrent()

        assertEquals(TalkPhase.LISTENING, talk.state.value.phase)
        assertEquals("", talk.state.value.answer)
        assertEquals(2, stt.sessions)
        assertEquals(2, tts.stopped)
    }

    @Test
    fun `modes that do not speak only show the answer`() = runTest {
        settings.settings.value =
            testSettings(
                modes = listOf(Mode("quiet", "Quiet", "test-model", "", speak = false)),
                defaultModeId = "quiet",
            )
        val talk = walkieTalkie()

        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        assertEquals("Hi there. How can I help?", talk.state.value.answer)
        assertEquals(emptyList(), tts.spoken)
    }

    @Test
    fun `uses the requested mode`() = runTest {
        val talk = walkieTalkie()

        talk.pttDown(modeId = "deep")
        talk.pttUp()
        advanceUntilIdle()

        assertEquals("test-model-deep", llm.requests.single().model)
    }

    @Test
    fun `API failures keep the partial answer and stop speaking`() = runTest {
        llm.script = listOf(ChatDelta.Text("Partial"), ChatDelta.Failed(LlmError.Network))
        val talk = walkieTalkie()

        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        val state = talk.state.value
        assertEquals(TalkError.Llm(LlmError.Network), state.error)
        assertEquals("Partial", state.answer)
        assertEquals(TalkPhase.IDLE, state.phase)
        assertEquals(emptyList(), tts.spoken)
    }

    @Test
    fun `refusals are reported`() = runTest {
        llm.script = listOf(ChatDelta.Refused("cyber"))
        val talk = walkieTalkie()

        talk.pttDown()
        talk.pttUp()
        advanceUntilIdle()

        assertEquals(TalkError.Refused("cyber"), talk.state.value.error)
    }

    @Test
    fun `cancel stops everything without sending`() = runTest {
        val talk = walkieTalkie()

        talk.pttDown()
        runCurrent()
        talk.cancel()
        advanceUntilIdle()

        assertEquals(TalkPhase.IDLE, talk.state.value.phase)
        assertEquals(emptyList(), llm.requests)
    }
}
