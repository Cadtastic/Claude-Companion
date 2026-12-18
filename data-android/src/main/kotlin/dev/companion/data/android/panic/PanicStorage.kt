package dev.companion.data.android.panic

import android.content.Context
import android.util.AtomicFile
import dev.companion.data.android.history.KeystoreHistoryKeySource
import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.panic.EncryptedPanicStore
import dev.companion.data.panic.PanicBlobStore
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Builds the sealed panic store (F17, ADR-0023). */
object PanicStorage {
    /**
     * Own Keystore alias, never touched by a duress wipe or by clearing
     * history, so an alert keeps its contacts while it runs.
     */
    const val KEY_ALIAS: String = "companion_panic"

    fun create(context: Context, onError: (Exception) -> Unit): EncryptedPanicStore = EncryptedPanicStore(
        // noBackupFilesDir: contacts and PIN hashes are personal, and useless without this device's key.
        store = AtomicFilePanicBlobStore(File(context.noBackupFilesDir, "panic.bin")),
        cipher = AesGcmHistoryCipher(KeystoreHistoryKeySource(KEY_ALIAS)),
        onError = onError,
    )
}

/** Crash-safe whole-file writes: a torn write never replaces the last good setup. */
internal class AtomicFilePanicBlobStore(file: File) : PanicBlobStore {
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
