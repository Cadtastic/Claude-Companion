package dev.companion.data.guard

import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.history.SoftwareKeySource
import dev.companion.data.reminders.ReminderBlobStore
import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EncryptedGuardStoreTest {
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

    private fun store() = EncryptedGuardStore(blobs, AesGcmHistoryCipher(keys), EmptyCoroutineContext) { errors += it }

    private val home =
        GuardHome(
            place = GeoPoint(47.123456, 8.654321),
            radiusMeters = 200,
            wifiSsids = setOf("SecretNet"),
            bluetoothDevices = setOf(BluetoothDeviceRef("AA:BB:CC:DD:EE:FF", "Kitchen speaker")),
        )

    @Test
    fun `starts off with no home`() = runTest {
        assertEquals(GuardState(), store().state.first())
    }

    @Test
    fun `stores the home sealed and reads it back`() = runTest {
        store().update { GuardState(GuardMode.AUTO, home) }

        val raw = String(blobs.bytes!!, Charsets.ISO_8859_1)
        assertFalse("SecretNet" in raw)
        assertFalse("47.123456" in raw)
        assertFalse("AA:BB:CC" in raw)
        assertEquals(GuardState(GuardMode.AUTO, home), store().state.first())
    }

    @Test
    fun `clearAll forgets everything and the key`() = runTest {
        val store = store()
        store.update { GuardState(GuardMode.ON, home) }
        store.clearAll()

        assertNull(blobs.bytes)
        assertEquals(GuardState(), store.state.first())
    }

    @Test
    fun `an unreadable blob is dropped`() = runTest {
        blobs.bytes = ByteArray(GARBAGE_SIZE) { it.toByte() }

        assertEquals(GuardState(), store().state.first())
        assertNull(blobs.bytes)
        assertTrue(errors.isNotEmpty())
    }

    @Test
    fun `a disk error keeps the blob for a later try`() = runTest {
        store().update { GuardState(GuardMode.ON, home) }
        blobs.failReads = true

        assertEquals(GuardState(), store().state.first())
        blobs.failReads = false
        assertEquals(GuardState(GuardMode.ON, home), store().state.first())
    }

    private companion object {
        const val GARBAGE_SIZE = 29
    }
}
