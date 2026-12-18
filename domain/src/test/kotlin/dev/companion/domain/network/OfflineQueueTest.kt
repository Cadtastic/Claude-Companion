package dev.companion.domain.network

import dev.companion.domain.fake.FakeConnectivityMonitor
import dev.companion.domain.fake.FakeSettingsRepository
import dev.companion.domain.fake.InMemoryOutbox
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Message
import dev.companion.domain.model.NetworkSettings
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.OutboxSettings
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.Role
import dev.companion.domain.model.SinkType
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class OfflineQueueTest {
    private val outbox = InMemoryOutbox()
    private val monitor = FakeConnectivityMonitor(Connectivity.OFFLINE)
    private val settings = FakeSettingsRepository()
    private var ids = 0
    private val queue = OfflineQueue(outbox, monitor, settings, clock = { 7L }, newId = { "e${++ids}" })

    private val photo =
        Message(
            Role.USER,
            listOf(ContentPart.Image(ImageBytes(byteArrayOf(1), "image/jpeg")), ContentPart.Text("what?")),
        )

    private val capture =
        Capture("c1", 1, "buy milk", listOf(CaptureItem(CaptureKind.NOTE, "buy milk")), structured = false)

    private fun limits(outbox: OutboxSettings) {
        settings.settings.value = testSettings(network = NetworkSettings(outbox = outbox))
    }

    @Test
    fun `reports online from the monitor and the policy`() = runTest {
        assertFalse(queue.isOnline())
        monitor.connectivity.value = Connectivity.CELLULAR
        assertTrue(queue.isOnline())
    }

    @Test
    fun `stores a question with its conversation, mode and origin`() = runTest {
        assertTrue(queue.offerQuestion("walkie-talkie", Message.user("hi"), "deep", QuestionOrigin.TALK))

        val entry = outbox.entries.value.single()
        assertEquals("e1", entry.id)
        assertEquals(7L, entry.createdAtMillis)
        assertEquals(
            OutboxPayload.Question("walkie-talkie", Message.user("hi"), "deep", QuestionOrigin.TALK),
            entry.payload,
        )
    }

    @Test
    fun `refuses new work once full instead of dropping older work`() = runTest {
        limits(OutboxSettings(maxItems = 1, maxPhotos = 1))
        assertTrue(queue.offerQuestion("c", Message.user("one"), null, QuestionOrigin.TALK))
        assertFalse(queue.offerQuestion("c", Message.user("two"), null, QuestionOrigin.TALK))
        assertEquals(1, outbox.entries.value.size)
    }

    @Test
    fun `limits photos separately`() = runTest {
        limits(OutboxSettings(maxItems = 5, maxPhotos = 1))
        assertTrue(queue.offerQuestion("look-1", photo, null, QuestionOrigin.LOOK))
        assertFalse(queue.offerQuestion("look-2", photo, null, QuestionOrigin.LOOK))
        assertTrue(queue.offerQuestion("c", Message.user("text is fine"), null, QuestionOrigin.TALK))
    }

    @Test
    fun `respects the per-feature switches`() = runTest {
        limits(OutboxSettings(queueQuestions = false, queueLook = false, retryCaptures = false))
        assertFalse(queue.offerQuestion("c", Message.user("hi"), null, QuestionOrigin.TALK))
        assertFalse(queue.offerQuestion("look-1", photo, null, QuestionOrigin.LOOK))
        assertFalse(queue.offerCapture(capture, listOf(SinkType.WEBHOOK), reorganize = true, keptLocally = true))
        assertTrue(outbox.entries.value.isEmpty())
    }

    @Test
    fun `retries only webhooks and organising`() = runTest {
        assertFalse(queue.offerCapture(capture, listOf(SinkType.EMAIL, SinkType.LOCAL), false, keptLocally = true))
        assertTrue(queue.offerCapture(capture, listOf(SinkType.EMAIL, SinkType.WEBHOOK), true, keptLocally = true))

        assertEquals(
            OutboxPayload.CaptureRetry(capture, listOf(SinkType.WEBHOOK), reorganize = true, keptLocally = true),
            outbox.entries.value.single().payload,
        )
    }

    @Test
    fun `a storage failure leaves the work with the caller`() = runTest {
        outbox.failWrites = true
        assertFalse(queue.offerQuestion("c", Message.user("hi"), null, QuestionOrigin.TALK))
    }
}
