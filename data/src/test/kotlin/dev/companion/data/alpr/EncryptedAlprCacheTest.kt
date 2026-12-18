package dev.companion.data.alpr

import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.history.SoftwareKeySource
import dev.companion.data.reminders.ReminderBlobStore
import dev.companion.domain.model.AlprArea
import dev.companion.domain.model.AlprCamera
import dev.companion.domain.model.GeoPoint
import kotlinx.coroutines.test.runTest
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncryptedAlprCacheTest {
    private class MemoryBlobStore : ReminderBlobStore {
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

    private fun cache() = EncryptedAlprCache(blobs, AesGcmHistoryCipher(keys), EmptyCoroutineContext) { errors += it }

    private val area =
        AlprArea(
            center = GeoPoint(47.123456, 8.654321),
            radiusMeters = 25_000,
            fetchedAtMillis = 1_234,
            cameras =
            listOf(
                AlprCamera("node/1", GeoPoint(47.1, 8.6), listOf(90.0, 270.0), "Flock Safety", "Town"),
                AlprCamera("way/2", GeoPoint(47.2, 8.7)),
            ),
        )

    @Test
    fun `round trips sealed, with no plaintext on disk`() = runTest {
        cache().save(area)

        val raw = String(blobs.bytes!!, Charsets.ISO_8859_1)
        assertFalse(raw.contains("47.123456"))
        assertFalse(raw.contains("Flock"))
        assertEquals(area, cache().load())
    }

    @Test
    fun `nothing saved loads as null`() = runTest {
        assertNull(cache().load())
    }

    @Test
    fun `an unreadable blob is dropped`() = runTest {
        cache().save(area)
        blobs.bytes!![blobs.bytes!!.size - 1] = (blobs.bytes!!.last() + 1).toByte()

        assertNull(cache().load())
        assertNull(blobs.bytes)
        assertEquals(1, errors.size)
    }

    @Test
    fun `clear deletes the blob and the key`() = runTest {
        cache().save(area)
        cache().clear()
        assertNull(blobs.bytes)
        assertTrue(cache().load() == null)
    }
}
