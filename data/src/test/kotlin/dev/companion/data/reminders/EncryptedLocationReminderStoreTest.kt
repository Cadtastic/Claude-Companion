package dev.companion.data.reminders

import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.history.SoftwareKeySource
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderTrigger
import dev.companion.domain.reminders.ReminderBook
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncryptedLocationReminderStoreTest {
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

    private fun store() = EncryptedLocationReminderStore(blobs, AesGcmHistoryCipher(keys), EmptyCoroutineContext) {
        errors += it
    }

    private val office = Place("p", "Secret Office", GeoPoint(47.123456, 8.654321), 150)
    private val reminder = LocationReminder("r", "p", "call Sam", ReminderTrigger.LEAVE, 42)

    @Test
    fun `stores places encrypted and reads them back`() = runTest {
        store().update { it.savePlace(office).addReminder(reminder).withPresence(mapOf("p" to Presence.INSIDE)) }

        val raw = String(blobs.bytes!!, Charsets.ISO_8859_1)
        assertFalse("Secret Office" in raw)
        assertFalse("47.123456" in raw)
        assertFalse("call Sam" in raw)

        val book = store().book.first()
        assertEquals(listOf(office), book.places)
        assertEquals(listOf(reminder), book.reminders)
        assertEquals(Presence.INSIDE, book.presenceOf("p"))
    }

    @Test
    fun `clear all deletes the blob and the key`() = runTest {
        val store = store()
        store.update { it.savePlace(office) }
        store.clearAll()
        assertNull(blobs.bytes)
        assertEquals(ReminderBook(), store.book.first())
    }

    @Test
    fun `a blob sealed with a lost key is dropped`() = runTest {
        store().update { it.savePlace(office) }
        keys.destroy()
        assertEquals(ReminderBook(), store().book.first())
        assertNull(blobs.bytes)
        assertEquals(1, errors.size)
    }

    @Test
    fun `a transient read failure never overwrites the stored book`() = runTest {
        store().update { it.savePlace(office) }
        val saved = blobs.bytes
        blobs.failReads = true
        val store = store()
        assertTrue(store.book.first().places.isEmpty())
        assertFailsWith<IOException> { store.update { it.savePlace(office.copy(id = "q", name = "Gym")) } }
        assertEquals(saved, blobs.bytes)
        blobs.failReads = false
        assertEquals(listOf(office), store().book.first().places)
    }
}
