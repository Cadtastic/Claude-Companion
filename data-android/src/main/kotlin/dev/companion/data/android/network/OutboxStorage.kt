package dev.companion.data.android.network

import android.content.Context
import dev.companion.data.android.capture.AtomicFileBlobStore
import dev.companion.data.android.history.KeystoreHistoryKeySource
import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.network.EncryptedOutbox
import java.io.File

/** Builds the encrypted offline queue (F7, ADR-0018). */
object OutboxStorage {
    /** Own Keystore alias, so clearing the queue never touches history, captures or the API key. */
    const val KEY_ALIAS: String = "companion_outbox"

    fun create(context: Context, onError: (Exception) -> Unit): EncryptedOutbox = EncryptedOutbox(
        // noBackupFilesDir: the ciphertext is useless without this device's Keystore key anyway.
        store = AtomicFileBlobStore(File(context.noBackupFilesDir, "outbox.bin")),
        cipher = AesGcmHistoryCipher(KeystoreHistoryKeySource(KEY_ALIAS)),
        onError = onError,
    )
}
