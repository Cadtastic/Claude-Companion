package dev.companion.data.trackers

import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.history.SoftwareKeySource
import dev.companion.data.reminders.ReminderBlobStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncryptedTrackerIgnoreStoreTest {
    private class MemoryBlobStore : ReminderBlobStore {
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

    private val blobs = MemoryBlobStore()
    private val keys = SoftwareKeySource()
    private val errors = mutableListOf<Exception>()

    private fun store() = EncryptedTrackerIgnoreStore(blobs, AesGcmHistoryCipher(keys), EmptyCoroutineContext) {
        errors +=
            it
    }

    @Test
    fun `starts empty`() = runTest {
        assertEquals(emptySet(), store().ignored.first())
    }

    @Test
    fun `stores keys sealed and reads them back`() = runTest {
        store().update { it + "TILE:AA:BB:CC:DD:EE:FF" + " " }

        val raw = String(blobs.bytes!!, Charsets.ISO_8859_1)
        assertFalse("AA:BB:CC" in raw)
        assertEquals(setOf("TILE:AA:BB:CC:DD:EE:FF"), store().ignored.first())
    }

    @Test
    fun `clearAll forgets everything`() = runTest {
        val store = store()
        store.update { setOf("TILE:AA") }
        store.clearAll()

        assertNull(blobs.bytes)
        assertEquals(emptySet(), store.ignored.first())
    }

    @Test
    fun `a blob that cannot be opened is dropped`() = runTest {
        blobs.bytes = ByteArray(40) { 7 }

        assertEquals(emptySet(), store().ignored.first())
        assertNull(blobs.bytes)
        assertTrue(errors.isNotEmpty())
    }

    @Test
    fun `a read failure keeps the blob for later`() = runTest {
        store().update { setOf("TILE:AA") }
        blobs.failReads = true

        assertEquals(emptySet(), store().ignored.first())
        blobs.failReads = false
        assertNotNull(blobs.bytes)
        assertEquals(setOf("TILE:AA"), store().ignored.first())
    }
}
