package dev.companion.data.android.reminders

import android.content.Context
import android.util.AtomicFile
import dev.companion.data.android.history.KeystoreHistoryKeySource
import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.reminders.EncryptedLocationReminderStore
import dev.companion.data.reminders.ReminderBlobStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Builds the encrypted store of places and location reminders (F11, ADR-0017). */
object ReminderStorage {
    /** Own Keystore alias, so clearing places never touches history, captures or the API key. */
    const val KEY_ALIAS: String = "companion_reminders"

    fun create(context: Context, onError: (Exception) -> Unit): EncryptedLocationReminderStore =
        EncryptedLocationReminderStore(
            // noBackupFilesDir: places are personal, and the ciphertext is useless without this device's key.
            store = AtomicFileReminderBlobStore(File(context.noBackupFilesDir, "places.bin")),
            cipher = AesGcmHistoryCipher(KeystoreHistoryKeySource(KEY_ALIAS)),
            onError = onError,
        )
}

/** Crash-safe whole-file writes: a torn write never replaces the last good book. */
internal class AtomicFileReminderBlobStore(file: File) : ReminderBlobStore {
    private val atomic = AtomicFile(file)

    override fun read(): ByteArray? = try {
        atomic.readFully()
    } catch (_: FileNotFoundException) {
        null
    }

    override fun write(bytes: ByteArray) {
        val out = atomic.startWrite()
        try {
            out.write(bytes)
            atomic.finishWrite(out)
        } catch (e: IOException) {
            atomic.failWrite(out)
            throw e
        }
    }

    override fun delete() {
        atomic.delete()
    }
}
