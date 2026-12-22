package dev.companion.domain.capture

import dev.companion.domain.fake.FakeCaptureOrganizer
import dev.companion.domain.fake.FakeCaptureSink
import dev.companion.domain.fake.FakeConnectivityMonitor
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.FakeSpeechToText
import dev.companion.domain.fake.InMemoryCaptureInbox
import dev.companion.domain.fake.InMemoryOutbox
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.CaptureError
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.CapturePhase
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkReport
import dev.companion.domain.model.SinkType
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SpeechResult
import dev.companion.domain.network.OfflineQueue
import dev.companion.domain.port.CaptureSink
import dev.companion.domain.port.OrganizeResult
import dev.companion.domain.speech.Dictation
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class VoiceCaptureTest {
    private val stt =
        FakeSpeechToText(
            whileListening = listOf(SpeechResult.Final("buy milk and"), SpeechResult.Partial("call")),
            afterStop = listOf(SpeechResult.Final("call the plumber")),
        )
    private val organizer =
        FakeCaptureOrganizer(
            OrganizeResult.Organized(
                listOf(
                    CaptureItem(CaptureKind.TASK, "Buy milk"),
                    CaptureItem(CaptureKind.TASK, "Call the plumber"),
                ),
            ),
        )
    private val inbox = InMemoryCaptureInbox()
    private val secrets = FakeSecretStore("test-key")
    private val webhook = FakeCaptureSink(SinkType.WEBHOOK)
    private val settings = FakeSettingsRepository(testSettings(capture = CaptureSettings(modeId = "deep")))

    private val outbox = InMemoryOutbox()
    private val monitor = FakeConnectivityMonitor(Connectivity.WIFI)
    private val queue = OfflineQueue(outbox, monitor, settings, clock = { 0 }, newId = { "entry-1" })

    private fun TestScope.voiceCapture(
        sinks: List<CaptureSink> = listOf(LocalListSink(inbox, settings), webhook),
        queue: OfflineQueue? = null,
    ) = VoiceCapture(
        dictation = Dictation(stt),
        organizer = organizer,
        sinks = sinks,
        inbox = inbox,
        settings = settings,
        apiKey = secrets,
        scope = CoroutineScope(StandardTestDispatcher(testScheduler)),
        clock = { 1_000L },
        newId = { "capture-1" },
        queue = queue,
    )

    private fun sinks(vararg types: SinkType) {
        settings.settings.value = testSettings(capture = CaptureSettings(sinks = types.toList()))
    }

    @Test
    fun `listens while held, organises with the configured mode and saves to the local list`() = runTest {
        val capture = voiceCapture()

        capture.pttDown()
        runCurrent()
        assertEquals(CapturePhase.LISTENING, capture.state.value.phase)
        assertEquals("buy milk and call", capture.state.value.transcript)
        assertTrue(organizer.calls.isEmpty())

        capture.pttUp()
        advanceUntilIdle()

        val state = capture.state.value
        assertEquals(CapturePhase.DONE, state.phase)
        assertNull(state.error)
        val call = organizer.calls.single()
        assertEquals("buy milk and call the plumber", call.transcript)
        assertEquals("deep", call.mode.id)
        assertEquals(CaptureSettings.DEFAULT_MAX_TOKENS, call.maxTokens)
        val saved = inbox.captures.value.single()
        assertEquals(saved, state.capture)
        assertEquals("capture-1", saved.id)
        assertEquals(1_000L, saved.createdAtMillis)
        assertTrue(saved.structured)
        assertEquals(listOf("Buy milk", "Call the plumber"), saved.items.map { it.title })
        assertEquals(listOf(SinkReport(SinkType.LOCAL, SinkOutcome.Delivered)), state.reports)
        assertTrue(webhook.delivered.isEmpty(), "webhook is not in the default sink list")
    }

    @Test
    fun `sends to every configured sink in order`() = runTest {
        sinks(SinkType.WEBHOOK, SinkType.LOCAL)
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(listOf(SinkType.WEBHOOK, SinkType.LOCAL), capture.state.value.reports.map { it.sink })
        assertEquals(1, webhook.delivered.size)
        assertEquals(1, inbox.captures.value.size)
    }

    @Test
    fun `keeps the transcript as one note when Claude cannot organise it`() = runTest {
        organizer.result = OrganizeResult.Failed(OrganizeFailure.Llm(LlmError.Network))
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        val state = capture.state.value
        assertEquals(CaptureError.NotOrganized(OrganizeFailure.Llm(LlmError.Network)), state.error)
        val saved = inbox.captures.value.single()
        assertFalse(saved.structured)
        assertEquals(CaptureKind.NOTE, saved.items.single().kind)
        assertEquals("buy milk and call the plumber", saved.items.single().details)
    }

    @Test
    fun `an organizer that throws still keeps the words`() = runTest {
        val capture =
            VoiceCapture(
                Dictation(stt),
                { _, _, _, _ -> error("bug") },
                listOf(LocalListSink(inbox, settings)),
                inbox,
                settings,
                secrets,
                CoroutineScope(StandardTestDispatcher(testScheduler)),
            )

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(CaptureError.NotOrganized(OrganizeFailure.Unreadable), capture.state.value.error)
        assertFalse(inbox.captures.value.single().structured)
    }

    @Test
    fun `an empty organised list falls back to the transcript`() = runTest {
        organizer.result = OrganizeResult.Organized(emptyList())
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertNull(capture.state.value.error)
        assertFalse(inbox.captures.value.single().structured)
    }

    @Test
    fun `an undelivered capture is kept on the device`() = runTest {
        sinks(SinkType.WEBHOOK)
        webhook.outcome = SinkOutcome.Failed("HTTP 500")
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        val state = capture.state.value
        assertEquals(CaptureError.KeptOnDevice, state.error)
        assertEquals(
            listOf(
                SinkReport(SinkType.WEBHOOK, SinkOutcome.Failed("HTTP 500")),
                SinkReport(SinkType.LOCAL, SinkOutcome.Delivered),
            ),
            state.reports,
        )
        assertEquals(1, inbox.captures.value.size)
    }

    @Test
    fun `offline, the words are kept as a note and queued for organising and the webhook`() = runTest {
        sinks(SinkType.LOCAL, SinkType.WEBHOOK)
        monitor.connectivity.value = Connectivity.OFFLINE
        webhook.outcome = SinkOutcome.Failed("UnknownHostException")
        val capture = voiceCapture(queue = queue)

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertTrue(organizer.calls.isEmpty())
        assertEquals(CaptureError.Queued, capture.state.value.error)
        val kept = inbox.captures.value.single()
        assertFalse(kept.structured)
        assertEquals(
            OutboxPayload.CaptureRetry(kept, listOf(SinkType.WEBHOOK), reorganize = true, keptLocally = true),
            outbox.entries.value.single().payload,
        )
    }

    @Test
    fun `an organise that fails for lack of a connection is retried later`() = runTest {
        organizer.result = OrganizeResult.Failed(OrganizeFailure.Llm(LlmError.Network))
        val capture = voiceCapture(queue = queue)

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(CaptureError.Queued, capture.state.value.error)
        val payload = outbox.entries.value.single().payload as OutboxPayload.CaptureRetry
        assertTrue(payload.reorganize)
        assertTrue(payload.sinks.isEmpty())
    }

    @Test
    fun `a delivered, organised capture is not queued`() = runTest {
        val capture = voiceCapture(queue = queue)

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertNull(capture.state.value.error)
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `offline with the local list broken is reported as not saved, not as queued`() = runTest {
        monitor.connectivity.value = Connectivity.OFFLINE
        inbox.failAdds = true
        val capture = voiceCapture(queue = queue)

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(CaptureError.NotDelivered, capture.state.value.error)
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `offline with the queue off still warns that it was not organised`() = runTest {
        monitor.connectivity.value = Connectivity.OFFLINE
        outbox.failWrites = true
        val capture = voiceCapture(queue = queue)

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(CaptureError.NotOrganized(OrganizeFailure.Llm(LlmError.Network)), capture.state.value.error)
    }

    @Test
    fun `a full queue falls back to keeping it on the device`() = runTest {
        sinks(SinkType.WEBHOOK)
        webhook.outcome = SinkOutcome.Failed("HTTP 500")
        outbox.failWrites = true
        val capture = voiceCapture(queue = queue)

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(CaptureError.KeptOnDevice, capture.state.value.error)
    }

    @Test
    fun `a sink that is not configured counts as not delivered`() = runTest {
        sinks(SinkType.WEBHOOK, SinkType.EMAIL)
        webhook.outcome = SinkOutcome.NotConfigured
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        val reports = capture.state.value.reports
        assertEquals(SinkOutcome.NotConfigured, reports[0].outcome)
        assertEquals(SinkOutcome.Failed("not available on this device"), reports[1].outcome)
        assertEquals(SinkReport(SinkType.LOCAL, SinkOutcome.Delivered), reports[2])
        assertEquals(CaptureError.KeptOnDevice, capture.state.value.error)
    }

    @Test
    fun `a webhook-only capture removes its draft once delivered`() = runTest {
        sinks(SinkType.WEBHOOK)
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertNull(capture.state.value.error)
        assertEquals(1, webhook.delivered.size)
        assertTrue(inbox.captures.value.isEmpty())
    }

    @Test
    fun `the transcript is saved before Claude sees it`() = runTest {
        sinks(SinkType.WEBHOOK)
        organizer.gate = CompletableDeferred()
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        runCurrent()

        val draft = inbox.captures.value.single()
        assertFalse(draft.structured)
        assertEquals("buy milk and call the plumber", draft.transcript)
    }

    @Test
    fun `an email draft alone does not count as kept`() = runTest {
        val email = FakeCaptureSink(SinkType.EMAIL)
        sinks(SinkType.EMAIL)
        val capture = voiceCapture(listOf(LocalListSink(inbox, settings), email))

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertNull(capture.state.value.error)
        assertEquals(1, email.delivered.size)
        assertTrue(inbox.captures.value.single().structured)
        assertEquals(SinkType.LOCAL, capture.state.value.reports.last().sink)
    }

    @Test
    fun `nothing kept anywhere is reported`() = runTest {
        sinks(SinkType.WEBHOOK)
        webhook.outcome = SinkOutcome.Failed("HTTP 500")
        inbox.failAdds = true
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(CaptureError.NotDelivered, capture.state.value.error)
        assertEquals(CapturePhase.DONE, capture.state.value.phase)
    }

    @Test
    fun `a press or cancel right after release cannot drop the words`() = runTest {
        val finalWords = CompletableDeferred<Unit>()
        val slowStt =
            dev.companion.domain.port.SpeechToText { awaitStop ->
                kotlinx.coroutines.flow.flow {
                    awaitStop()
                    finalWords.await()
                    emit(SpeechResult.Final("remember the keys"))
                }
            }
        val capture =
            VoiceCapture(
                Dictation(slowStt),
                organizer,
                listOf(LocalListSink(inbox, settings)),
                inbox,
                settings,
                secrets,
                CoroutineScope(StandardTestDispatcher(testScheduler)),
            )

        capture.pttDown()
        runCurrent()
        capture.pttUp()
        runCurrent()
        capture.pttDown()
        capture.cancel()
        finalWords.complete(Unit)
        advanceUntilIdle()

        assertEquals(CapturePhase.DONE, capture.state.value.phase)
        assertEquals("remember the keys", organizer.calls.single().transcript)
    }

    @Test
    fun `words heard before a speech failure are kept`() = runTest {
        stt.whileListening =
            listOf(SpeechResult.Final("call mum"), SpeechResult.Error(SpeechError.MicrophoneUnavailable))
        stt.afterStop = emptyList()
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals("call mum", organizer.calls.single().transcript)
    }

    @Test
    fun `nothing heard sends nothing`() = runTest {
        stt.whileListening = emptyList()
        stt.afterStop = emptyList()
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(CapturePhase.IDLE, capture.state.value.phase)
        assertEquals(CaptureError.NothingHeard, capture.state.value.error)
        assertTrue(organizer.calls.isEmpty())
        assertTrue(inbox.captures.value.isEmpty())
    }

    @Test
    fun `speech errors are reported`() = runTest {
        stt.whileListening = listOf(SpeechResult.Error(SpeechError.MicrophonePermission))
        stt.afterStop = emptyList()
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertEquals(CaptureError.Speech(SpeechError.MicrophonePermission), capture.state.value.error)
        assertTrue(organizer.calls.isEmpty())
    }

    @Test
    fun `cancel while listening discards the capture`() = runTest {
        val capture = voiceCapture()

        capture.pttDown()
        runCurrent()
        capture.cancel()
        advanceUntilIdle()

        assertEquals(CapturePhase.IDLE, capture.state.value.phase)
        assertTrue(organizer.calls.isEmpty())
    }

    @Test
    fun `presses and cancel while organising cannot lose the capture`() = runTest {
        val gate = CompletableDeferred<Unit>()
        organizer.gate = gate
        val capture = voiceCapture()

        capture.pttDown()
        capture.pttUp()
        runCurrent()
        assertEquals(CapturePhase.ORGANIZING, capture.state.value.phase)

        capture.pttDown()
        capture.cancel()
        runCurrent()
        assertEquals(CapturePhase.ORGANIZING, capture.state.value.phase)
        assertEquals(1, stt.sessions)

        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(CapturePhase.DONE, capture.state.value.phase)
        assertEquals(1, inbox.captures.value.size)
    }

    @Test
    fun `reset returns to idle after a finished capture`() = runTest {
        val capture = voiceCapture()
        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        capture.reset()

        assertEquals(CapturePhase.IDLE, capture.state.value.phase)
        assertNull(capture.state.value.capture)
    }

    @Test
    fun `fallback titles are cut at a word boundary`() {
        assertEquals("short note", VoiceCapture.titleFrom("  short   note "))
        val long = "word ".repeat(30).trim()
        val title = VoiceCapture.titleFrom(long)
        assertTrue(title.endsWith("…"))
        assertTrue(title.length <= VoiceCapture.TITLE_LENGTH + 1)
        assertFalse(title.removeSuffix("…").endsWith(" "))
    }

    @Test
    fun `without an api key a capture is a plain note and not an error`() = runTest {
        secrets.skipApiKey()
        val capture = voiceCapture(queue = queue)

        capture.pttDown()
        capture.pttUp()
        advanceUntilIdle()

        assertNull(capture.state.value.error)
        assertTrue(organizer.calls.isEmpty())
        val saved = inbox.captures.value.single()
        assertFalse(saved.structured)
        assertEquals("buy milk and call the plumber", saved.items.single().details)
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `without an api key an offline note only waits for its webhook`() = runTest {
        secrets.skipApiKey()
        monitor.connectivity.value = Connectivity.OFFLINE
        val local = voiceCapture(queue = queue)
        local.pttDown()
        local.pttUp()
        advanceUntilIdle()
        assertNull(local.state.value.error)
        assertTrue(outbox.entries.value.isEmpty(), "there is nothing to organise later")

        sinks(SinkType.LOCAL, SinkType.WEBHOOK)
        webhook.outcome = SinkOutcome.Failed("offline")
        val sent = voiceCapture(queue = queue)
        sent.pttDown()
        sent.pttUp()
        advanceUntilIdle()

        assertEquals(CaptureError.Queued, sent.state.value.error)
        val retry = outbox.entries.value.single().payload as OutboxPayload.CaptureRetry
        assertFalse(retry.reorganize)
        assertEquals(listOf(SinkType.WEBHOOK), retry.sinks)
    }
}
