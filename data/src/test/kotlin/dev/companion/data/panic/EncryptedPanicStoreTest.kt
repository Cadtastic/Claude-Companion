package dev.companion.data.panic

import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.history.SoftwareKeySource
import dev.companion.domain.model.ActiveAlert
import dev.companion.domain.model.ContactKind
import dev.companion.domain.model.PanicContact
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicSetup
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncryptedPanicStoreTest {
    private class MemoryBlobStore : PanicBlobStore {
        var bytes: ByteArray? = null

        override fun read(): ByteArray? = bytes

        override fun write(bytes: ByteArray) {
            this.bytes = bytes
        }

        override fun delete() {
            bytes = null
        }
    }

    private val blobs = MemoryBlobStore()
    private val keys = SoftwareKeySource()
    private val errors = mutableListOf<Exception>()
    private val hasher = Pbkdf2PinHasher(iterations = 1_000)

    private fun store() = EncryptedPanicStore(blobs, AesGcmHistoryCipher(keys), EmptyCoroutineContext) { errors += it }

    private val setup =
        PanicSetup(
            contacts =
            listOf(
                PanicContact("c1", "Sam", ContactKind.NTFY, "https://ntfy.sh/secret-topic-123", "tk_secret"),
                PanicContact("c2", "Home", ContactKind.JSON_WEBHOOK, "https://hooks.example/abc"),
            ),
            message = "Alex here, please call",
            safePin = hasher.hash("1234"),
            duressPin = hasher.hash("4321"),
            wipeOnDuress = true,
        )

    @Test
    fun `setup and alert are sealed and read back by a new instance`() = runTest {
        store().saveSetup(setup)
        val alert =
            ActiveAlert(
                "a",
                10,
                sequence = 3,
                duress = true,
                lastUpdateAtMillis = 20,
                alertDelivered = true,
                duressDelivered = true,
                pendingFinal = PanicEvent.SAFE,
            )
        store().saveActiveAlert(alert)

        val raw = String(blobs.bytes!!, Charsets.ISO_8859_1)
        listOf("secret-topic-123", "tk_secret", "Alex here", "Sam").forEach { assertFalse(it in raw, it) }

        val reopened = store()
        val read = reopened.setup.first()
        assertEquals(setup.contacts, read.contacts)
        assertEquals(setup.message, read.message)
        assertTrue(hasher.matches("1234", read.safePin!!))
        assertTrue(hasher.matches("4321", read.duressPin!!))
        assertTrue(read.wipeOnDuress)
        assertEquals(alert, reopened.activeAlert())
    }

    @Test
    fun `a blob from a lost key is dropped, not fatal`() = runTest {
        store().saveSetup(setup)
        keys.destroy()

        assertEquals(PanicSetup(), store().setup.first())
        assertNull(blobs.bytes)
        assertEquals(1, errors.size)
    }

    @Test
    fun `clearAll forgets everything`() = runTest {
        val store = store()
        store.saveSetup(setup)
        store.saveActiveAlert(ActiveAlert("a", 1))

        store.clearAll()

        assertEquals(PanicSetup(), store.setup.first())
        assertNull(store.activeAlert())
        assertNull(blobs.bytes)
    }
}
