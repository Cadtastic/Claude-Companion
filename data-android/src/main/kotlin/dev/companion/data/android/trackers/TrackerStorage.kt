package dev.companion.data.android.trackers

import android.content.Context
import dev.companion.data.android.history.KeystoreHistoryKeySource
import dev.companion.data.android.reminders.AtomicFileReminderBlobStore
import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.trackers.EncryptedTrackerIgnoreStore
import java.io.File

/** Builds the encrypted list of trackers the user ignored (F14, ADR-0026). */
object TrackerStorage {
    /** Own Keystore alias, so forgetting ignored tags never touches anything else. */
    const val KEY_ALIAS: String = "companion_trackers"

    fun create(context: Context, onError: (Exception) -> Unit): EncryptedTrackerIgnoreStore =
        EncryptedTrackerIgnoreStore(
            // noBackupFilesDir: your own tags' addresses say what you carry, and the ciphertext is useless elsewhere.
            store = AtomicFileReminderBlobStore(File(context.noBackupFilesDir, "trackers-ignored.bin")),
            cipher = AesGcmHistoryCipher(KeystoreHistoryKeySource(KEY_ALIAS)),
            onError = onError,
        )
}
