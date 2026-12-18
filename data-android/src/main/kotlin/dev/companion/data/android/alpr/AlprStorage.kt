package dev.companion.data.android.alpr

import android.content.Context
import dev.companion.data.alpr.EncryptedAlprCache
import dev.companion.data.android.history.KeystoreHistoryKeySource
import dev.companion.data.android.reminders.AtomicFileReminderBlobStore
import dev.companion.data.history.AesGcmHistoryCipher
import java.io.File

/** Builds the sealed offline cache of plate-reader cameras (F13, ADR-0027). */
object AlprStorage {
    /** Own Keystore alias, so clearing the cache never touches places, history or the guard's home. */
    const val KEY_ALIAS: String = "companion_alpr"

    fun create(context: Context, onError: (Exception) -> Unit): EncryptedAlprCache = EncryptedAlprCache(
        // noBackupFilesDir: the area's centre says roughly where you have been.
        store = AtomicFileReminderBlobStore(File(context.noBackupFilesDir, "alpr.bin")),
        cipher = AesGcmHistoryCipher(KeystoreHistoryKeySource(KEY_ALIAS)),
        onError = onError,
    )
}
