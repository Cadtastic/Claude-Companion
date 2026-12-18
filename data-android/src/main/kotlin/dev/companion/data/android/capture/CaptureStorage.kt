package dev.companion.data.android.capture

import android.content.Context
import android.util.AtomicFile
import dev.companion.data.android.history.KeystoreHistoryKeySource
import dev.companion.data.capture.CaptureBlobStore
import dev.companion.data.capture.EncryptedCaptureInbox
import dev.companion.data.history.AesGcmHistoryCipher
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Builds the encrypted local capture list (F9, ADR-0012). */
object CaptureStorage {
    /** Own Keystore alias, so clearing captures never touches history or the API key. */
    const val KEY_ALIAS: String = "companion_captures"

    fun create(context: Context, onError: (Exception) -> Unit): EncryptedCaptureInbox = EncryptedCaptureInbox(
        // noBackupFilesDir: the ciphertext is useless without this device's Keystore key anyway.
        store = AtomicFileBlobStore(File(context.noBackupFilesDir, "captures.bin")),
        cipher = AesGcmHistoryCipher(KeystoreHistoryKeySource(KEY_ALIAS)),
        onError = onError,
    )
}

/** Crash-safe whole-file writes: a torn write never replaces the last good list. */
internal class AtomicFileBlobStore(file: File) : CaptureBlobStore {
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
