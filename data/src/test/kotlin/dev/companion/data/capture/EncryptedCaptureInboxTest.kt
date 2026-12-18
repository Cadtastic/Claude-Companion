package dev.companion.data.capture

import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.history.SoftwareKeySource
import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.security.KeyStoreException
import java.security.ProviderException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncryptedCaptureInboxTest {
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

    private fun inbox() = EncryptedCaptureInbox(store, AesGcmHistoryCipher(keys), EmptyCoroutineContext) {
        errors += it
    }

    private fun capture(id: String, title: String = "Buy milk") = Capture(
        id = id,
        createdAtMillis = 42,
        transcript = "secret ramble $id",
        items = listOf(CaptureItem(CaptureKind.TASK, title, "d", "Friday", listOf("home"))),
        structured = id != "raw",
    )

    @Test
    fun `stores captures encrypted, newest first, and reads them back`() = runTest {
        val first = inbox()
        first.add(capture("a"), maxCaptures = 10)
        first.add(capture("raw"), maxCaptures = 10)

        val plain = String(store.bytes!!, Charsets.ISO_8859_1)
        assertFalse("secret ramble" in plain)
        assertFalse("Buy milk" in plain)

        assertEquals(listOf(capture("raw"), capture("a")), inbox().captures.first())
    }

    @Test
    fun `keeps at most the configured number and replaces a repeated id`() = runTest {
        val inbox = inbox()
        inbox.add(capture("a"), 2)
        inbox.add(capture("b"), 2)
        inbox.add(capture("c"), 2)
        inbox.add(capture("b", title = "Changed"), 2)

        val ids = inbox.captures.first().map { it.id }
        assertEquals(listOf("b", "c"), ids)
        assertEquals("Changed", inbox.captures.first().first().items.single().title)
    }

    @Test
    fun `remove and clear`() = runTest {
        val inbox = inbox()
        inbox.add(capture("a"), 10)
        inbox.add(capture("b"), 10)

        inbox.remove("a")
        assertEquals(listOf("b"), inbox.captures.first().map { it.id })

        inbox.clearAll()
        assertTrue(inbox.captures.first().isEmpty())
        assertNull(store.bytes)
    }

    @Test
    fun `a lost key drops the unreadable list`() = runTest {
        inbox().add(capture("a"), 10)
        keys.destroy()

        assertTrue(inbox().captures.first().isEmpty())
        assertNull(store.bytes)
        assertEquals(1, errors.size)
    }

    @Test
    fun `a transient failure shows an empty list but never overwrites what is stored`() = runTest {
        inbox().add(capture("a"), 10)
        val saved = store.bytes
        keys.available = false
        keys.failure = { ProviderException("keystore busy") }
        val inbox = inbox()

        assertTrue(inbox.captures.first().isEmpty())
        assertFailsWith<ProviderException> { inbox.add(capture("b"), 10) }
        assertTrue(saved.contentEquals(store.bytes))

        keys.available = true
        assertEquals(listOf("a"), inbox().captures.first().map { it.id })
    }

    @Test
    fun `a temporary keystore error never deletes the list`() = runTest {
        inbox().add(capture("a"), 10)
        val saved = store.bytes
        keys.available = false
        keys.failure = { KeyStoreException("keystore not ready") }

        assertTrue(inbox().captures.first().isEmpty())
        assertTrue(saved.contentEquals(store.bytes))

        keys.available = true
        assertEquals(listOf("a"), inbox().captures.first().map { it.id })
    }
}
