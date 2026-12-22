package dev.companion.domain.network

import dev.companion.domain.fake.FakeCaptureOrganizer
import dev.companion.domain.fake.FakeCaptureSink
import dev.companion.domain.fake.FakeConnectivityMonitor
import dev.companion.domain.fake.FakeLlmGateway
import dev.companion.domain.fake.FakeSecretStore
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryCaptureInbox
import dev.companion.domain.fake.InMemoryConversationRepositoryFake
import dev.companion.domain.fake.InMemoryOutbox
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.CaptureSettings
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.DropReason
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.model.NetworkSettings
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.OutboxEntry
import dev.companion.domain.model.OutboxEvent
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.OutboxSettings
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.OrganizeResult
import dev.companion.domain.usecase.AskClaude
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OutboxDrainerTest {
    private val outbox = InMemoryOutbox()
    private val monitor = FakeConnectivityMonitor(Connectivity.CELLULAR)
    private val settings = FakeSettingsRepository()
    private val llm = FakeLlmGateway(FakeLlmGateway.answer("It is noon."))
    private val conversations = InMemoryConversationRepositoryFake()
    private val organizer =
        FakeCaptureOrganizer(OrganizeResult.Organized(listOf(CaptureItem(CaptureKind.TASK, "Buy milk"))))
    private val webhook = FakeCaptureSink(SinkType.WEBHOOK)
    private val inbox = InMemoryCaptureInbox()
    private val secrets = FakeSecretStore("test-key")
    private var now = 1_000L

    private val drainer =
        OutboxDrainer(
            outbox = outbox,
            monitor = monitor,
            settings = settings,
            askClaude = AskClaude(llm, conversations, settings),
            organizer = organizer,
            sinks = listOf(webhook),
            inbox = inbox,
            apiKey = secrets,
            clock = { now },
        )

    private fun question(id: String = "q1", text: String = "what time is it?", createdAt: Long = 1_000L) = OutboxEntry(
        id,
        createdAt,
        OutboxPayload.Question("walkie-talkie", Message.user(text), "deep", QuestionOrigin.TALK),
    )

    private val note =
        Capture("c1", 1, "buy milk", listOf(CaptureItem(CaptureKind.NOTE, "buy milk", "buy milk")), structured = false)

    private fun retry(
        sinks: List<SinkType> = listOf(SinkType.WEBHOOK),
        reorganize: Boolean = true,
        kept: Boolean = true,
    ) = OutboxEntry("r1", 1_000L, OutboxPayload.CaptureRetry(note, sinks, reorganize, kept))

    private fun TestScope.recordEvents(): List<OutboxEvent> {
        val events = mutableListOf<OutboxEvent>()
        backgroundScope.launch { drainer.events.toList(events) }
        runCurrent()
        return events
    }

    @Test
    fun `asks a queued question once online, saves it to history and offers the answer`() = runTest {
        outbox.add(question())
        val events = recordEvents()

        assertEquals(OutboxDrainer.Pass.EMPTY, drainer.drainOnce())
        runCurrent()

        assertTrue(outbox.entries.value.isEmpty())
        assertEquals("test-model-deep", llm.requests.single().model)
        assertEquals(2, conversations.get("walkie-talkie")?.messages?.size)
        val answered = drainer.answers.value.single()
        assertEquals("what time is it?", answered.question)
        assertEquals("It is noon.", answered.answer)
        assertEquals(listOf<OutboxEvent>(answered), events)

        drainer.acknowledge("q1")
        assertTrue(drainer.answers.value.isEmpty())
    }

    @Test
    fun `sends nothing while offline`() = runTest {
        monitor.connectivity.value = Connectivity.OFFLINE
        outbox.add(question())

        assertEquals(OutboxDrainer.Pass.OFFLINE, drainer.drainOnce())
        assertTrue(llm.requests.isEmpty())
        assertEquals(1, outbox.entries.value.size)
    }

    @Test
    fun `a lost connection keeps the entry without counting an attempt`() = runTest {
        outbox.add(question())
        llm.script = listOf(ChatDelta.Failed(LlmError.Network))

        assertEquals(OutboxDrainer.Pass.STALLED, drainer.drainOnce())
        assertEquals(0, outbox.entries.value.single().attempts)
    }

    @Test
    fun `a busy API counts attempts and gives up after the limit`() = runTest {
        settings.settings.value = testSettings(network = NetworkSettings(outbox = OutboxSettings(maxAttempts = 2)))
        outbox.add(question())
        llm.script = listOf(ChatDelta.Failed(LlmError.Overloaded))
        val events = recordEvents()

        drainer.drainOnce()
        assertEquals(1, outbox.entries.value.single().attempts)
        drainer.drainOnce()
        runCurrent()

        assertTrue(outbox.entries.value.isEmpty())
        assertEquals(DropReason.TooManyAttempts(LlmError.Overloaded), (events.single() as OutboxEvent.Dropped).reason)
    }

    @Test
    fun `entries wait in order behind a failing one`() = runTest {
        outbox.add(question("q1"))
        outbox.add(question("q2", "second"))
        llm.script = listOf(ChatDelta.Failed(LlmError.RateLimited))

        drainer.drainOnce()

        assertEquals(1, llm.requests.size)
        assertEquals(listOf("q1", "q2"), outbox.entries.value.map { it.id })
    }

    @Test
    fun `drops expired entries unsent and rejected ones for good`() = runTest {
        now = 1_000L + OutboxSettings().maxAgeMillis + 1
        outbox.add(question("old", createdAt = 1_000L))
        outbox.add(question("bad", createdAt = now))
        llm.script = listOf(ChatDelta.Failed(LlmError.InvalidRequest("too long")))
        val events = recordEvents()

        assertEquals(OutboxDrainer.Pass.EMPTY, drainer.drainOnce())
        runCurrent()

        assertEquals(1, llm.requests.size)
        assertTrue(outbox.entries.value.isEmpty())
        assertEquals(
            listOf(DropReason.Expired, DropReason.Rejected("too long")),
            events.map { (it as OutboxEvent.Dropped).reason },
        )
    }

    @Test
    fun `organises a queued capture, updates the local list and sends it to the webhook`() = runTest {
        inbox.add(note, 10)
        outbox.add(retry())

        assertEquals(OutboxDrainer.Pass.EMPTY, drainer.drainOnce())

        val organized = note.copy(items = listOf(CaptureItem(CaptureKind.TASK, "Buy milk")), structured = true)
        assertEquals(listOf(organized), inbox.captures.value)
        assertEquals(listOf(organized), webhook.delivered)
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `an unreadable organise keeps the note and still delivers it`() = runTest {
        organizer.result = OrganizeResult.Failed(OrganizeFailure.Unreadable)
        outbox.add(retry())

        drainer.drainOnce()

        assertEquals(listOf(note), webhook.delivered)
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `organising without a connection waits`() = runTest {
        organizer.result = OrganizeResult.Failed(OrganizeFailure.Llm(LlmError.Network))
        outbox.add(retry())

        assertEquals(OutboxDrainer.Pass.STALLED, drainer.drainOnce())
        assertTrue(webhook.delivered.isEmpty())
        assertEquals(0, outbox.entries.value.single().attempts)
    }

    @Test
    fun `a webhook that still fails keeps the organised capture queued`() = runTest {
        webhook.outcome = SinkOutcome.Failed("503")
        outbox.add(retry())

        assertEquals(OutboxDrainer.Pass.STALLED, drainer.drainOnce())

        val left = outbox.entries.value.single()
        assertEquals(1, left.attempts)
        val payload = left.payload as OutboxPayload.CaptureRetry
        assertEquals(false, payload.reorganize)
        assertTrue(payload.capture.structured)
        assertEquals(1, organizer.calls.size)
    }

    @Test
    fun `without a local sink the safety copy goes once the webhook has it`() = runTest {
        settings.settings.value = testSettings(capture = CaptureSettings(sinks = listOf(SinkType.WEBHOOK)))
        inbox.add(note, 10)
        outbox.add(retry(reorganize = false))

        drainer.drainOnce()

        assertTrue(inbox.captures.value.isEmpty())
        assertEquals(listOf(note), webhook.delivered)
    }

    @Test
    fun `run waits for a connection, then drains`() = runTest {
        monitor.connectivity.value = Connectivity.OFFLINE
        outbox.add(question())
        backgroundScope.launch { drainer.run() }
        runCurrent()
        assertTrue(llm.requests.isEmpty())

        monitor.connectivity.value = Connectivity.WIFI
        runCurrent()

        assertTrue(outbox.entries.value.isEmpty())
        assertEquals(1, drainer.answers.value.size)
    }

    @Test
    fun `run backs off after a failure and retries`() = runTest {
        outbox.add(question())
        llm.script = listOf(ChatDelta.Failed(LlmError.Overloaded))
        backgroundScope.launch { drainer.run() }
        runCurrent()
        assertEquals(1, llm.requests.size)

        llm.script = FakeLlmGateway.answer("Later.")
        advanceTimeBy(OutboxSettings.DEFAULT_RETRY_DELAY_MS + 1)
        runCurrent()

        assertEquals(2, llm.requests.size)
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `expired entries are purged even while offline`() = runTest {
        monitor.connectivity.value = Connectivity.OFFLINE
        outbox.add(question())
        now += OutboxSettings().maxAgeMillis + 1

        drainer.purgeExpired()

        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `a capture whose only copy was the queue moves to the local list when dropped`() = runTest {
        outbox.add(retry(kept = false))
        now += OutboxSettings().maxAgeMillis + 1

        drainer.purgeExpired()

        assertEquals(listOf(note), inbox.captures.value)
    }

    @Test
    fun `a capture nobody took is kept locally rather than lost`() = runTest {
        webhook.outcome = SinkOutcome.NotConfigured
        outbox.add(retry(kept = false))

        drainer.drainOnce()

        assertEquals("Buy milk", inbox.captures.value.single().items.single().title)
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `a note deleted meanwhile is not brought back by organising`() = runTest {
        outbox.add(retry())

        drainer.drainOnce()

        assertTrue(inbox.captures.value.isEmpty())
        assertEquals(1, webhook.delivered.size)
    }

    @Test
    fun `a failing capture retry does not hold up questions`() = runTest {
        webhook.outcome = SinkOutcome.Failed("503")
        outbox.add(retry(reorganize = false))
        outbox.add(question())

        assertEquals(OutboxDrainer.Pass.STALLED, drainer.drainOnce())

        assertEquals(listOf("r1"), outbox.entries.value.map { it.id })
        assertEquals(1, drainer.answers.value.size)
    }

    @Test
    fun `entries cleared mid-pass are not sent`() = runTest {
        outbox.add(question("q1"))
        outbox.add(question("q2", "second"))
        val gated =
            OutboxDrainer(
                outbox = outbox,
                monitor = monitor,
                settings = settings,
                askClaude =
                AskClaude(
                    { request ->
                        outbox.entries.value = emptyList()
                        FakeLlmGateway(FakeLlmGateway.answer("ok")).stream(request)
                    },
                    conversations,
                    settings,
                ),
                organizer = organizer,
                sinks = listOf(webhook),
                inbox = inbox,
                apiKey = secrets,
                clock = { now },
            )

        gated.drainOnce()

        assertEquals(1, gated.answers.value.size)
    }

    @Test
    fun `forget drops answers not shown yet`() = runTest {
        outbox.add(question())
        drainer.drainOnce()

        drainer.forget()

        assertTrue(drainer.answers.value.isEmpty())
    }

    @Test
    fun `a storage failure does not stop the drainer`() = runTest {
        val flaky =
            object : dev.companion.domain.port.Outbox by outbox {
                var failures = 1

                override suspend fun remove(id: String) {
                    if (failures-- > 0) error("disk")
                    outbox.remove(id)
                }
            }
        flaky.add(question())
        val resilient =
            OutboxDrainer(
                flaky,
                monitor,
                settings,
                AskClaude(llm, conversations, settings),
                organizer,
                listOf(webhook),
                inbox,
                secrets,
                clock = { now },
            )
        backgroundScope.launch { resilient.run() }
        runCurrent()
        advanceTimeBy(OutboxSettings.DEFAULT_RETRY_DELAY_MS + 1)
        runCurrent()

        assertTrue(outbox.entries.value.isEmpty())
        // Answered once, never asked twice.
        assertEquals(1, llm.requests.size)
    }

    @Test
    fun `backoff doubles up to the cap`() {
        assertEquals(10L, OutboxDrainer.backoff(10, 50, 1))
        assertEquals(20L, OutboxDrainer.backoff(10, 50, 2))
        assertEquals(40L, OutboxDrainer.backoff(10, 50, 3))
        assertEquals(50L, OutboxDrainer.backoff(10, 50, 4))
        assertEquals(50L, OutboxDrainer.backoff(10, 50, 99))
    }

    @Test
    fun `without an api key a note is delivered as it is, even behind a question`() = runTest {
        secrets.skipApiKey()
        organizer.result = OrganizeResult.Failed(OrganizeFailure.Llm(LlmError.MissingApiKey))
        outbox.add(question())
        outbox.add(retry())

        assertEquals(OutboxDrainer.Pass.NEEDS_KEY, drainer.drainOnce())

        assertEquals(listOf(note), webhook.delivered)
        val waiting = outbox.entries.value.single()
        assertEquals("q1", waiting.id)
        assertEquals(0, waiting.attempts)
        assertTrue(llm.requests.isEmpty())
    }

    @Test
    fun `a waiting question is asked as soon as a key is added`() = runTest {
        secrets.skipApiKey()
        outbox.add(question())
        backgroundScope.launch { drainer.run() }
        runCurrent()
        assertTrue(llm.requests.isEmpty())

        secrets.setApiKey("test-key")
        runCurrent()

        assertEquals(1, llm.requests.size)
        assertTrue(outbox.entries.value.isEmpty())
    }
}
