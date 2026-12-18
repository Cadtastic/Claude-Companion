package dev.companion.data.network

import dev.companion.data.capture.CaptureBlobStore
import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.history.SoftwareKeySource
import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.model.ContentPart
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.Message
import dev.companion.domain.model.OutboxEntry
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.Role
import dev.companion.domain.model.SinkType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncryptedOutboxTest {
    private class MemoryBlobStore : CaptureBlobStore {
        var bytes: ByteArray? = null
        var failReads: Boolean = false

        override fun read(): ByteArray? {
            if (failReads) throw IOException("disk")
            return bytes
        }

        override fun write(bytes: ByteArray) {
            this.bytes = bytes
        }

        override fun delete() {
            bytes = null
        }
    }

    private val store = MemoryBlobStore()
    private val keys = SoftwareKeySource()
    private val errors = mutableListOf<Exception>()

    private fun outbox() = EncryptedOutbox(store, AesGcmHistoryCipher(keys), EmptyCoroutineContext, onError = {
        errors +=
            it
    })

    private val photo =
        Message(
            Role.USER,
            listOf(ContentPart.Image(ImageBytes(byteArrayOf(1, 2, 3), "image/jpeg")), ContentPart.Text("secret label")),
        )

    private val question =
        OutboxEntry("q1", 5, OutboxPayload.Question("look-1", photo, "deep", QuestionOrigin.LOOK), attempts = 2)

    private val retry =
        OutboxEntry(
            "r1",
            6,
            OutboxPayload.CaptureRetry(
                Capture("c1", 1, "secret ramble", listOf(CaptureItem(CaptureKind.NOTE, "secret ramble")), false),
                listOf(SinkType.WEBHOOK),
                reorganize = true,
                keptLocally = false,
            ),
        )

    @Test
    fun `stores entries encrypted, in order, photos included, and reads them back`() = runTest {
        val first = outbox()
        first.add(question)
        first.add(retry)

        val text = String(store.bytes!!, Charsets.ISO_8859_1)
        assertFalse(text.contains("secret"))

        assertEquals(listOf(question, retry), outbox().entries.first())
    }

    @Test
    fun `update replaces in place and remove deletes`() = runTest {
        val outbox = outbox()
        outbox.add(question)
        outbox.add(retry)

        outbox.update(question.copy(attempts = 3))
        outbox.remove("r1")

        assertEquals(listOf(question.copy(attempts = 3)), outbox().entries.first())
    }

    @Test
    fun `an empty queue leaves no ciphertext behind`() = runTest {
        val outbox = outbox()
        outbox.add(question)
        outbox.remove("q1")

        assertNull(store.bytes)
    }

    @Test
    fun `clearing destroys the key`() = runTest {
        val outbox = outbox()
        outbox.add(question)
        val leftover = store.bytes

        outbox.clearAll()

        assertNull(store.bytes)
        assertTrue(outbox.entries.first().isEmpty())
        // A copy of the old ciphertext (say, on flash) can no longer be opened.
        store.bytes = leftover
        assertTrue(outbox().entries.first().isEmpty())
    }

    @Test
    fun `a blob sealed with a lost key is dropped`() = runTest {
        outbox().add(question)
        keys.destroy()

        assertTrue(outbox().entries.first().isEmpty())
        assertNull(store.bytes)
        assertEquals(1, errors.size)
    }

    @Test
    fun `a read failure never overwrites what is stored`() = runTest {
        outbox().add(question)
        val saved = store.bytes
        store.failReads = true

        val broken = outbox()
        assertTrue(broken.entries.first().isEmpty())
        runCatching { broken.add(retry) }

        assertTrue(saved.contentEquals(store.bytes))
    }
}
