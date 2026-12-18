package dev.companion.data.android.guard

import android.content.Context
import dev.companion.data.android.history.KeystoreHistoryKeySource
import dev.companion.data.android.reminders.AtomicFileReminderBlobStore
import dev.companion.data.guard.EncryptedGuardStore
import dev.companion.data.history.AesGcmHistoryCipher
import java.io.File

/** Builds the encrypted store of the guard's switch and home rules (F12, ADR-0020). */
object GuardStorage {
    /** Own Keystore alias, so forgetting the home never touches places, history or the API key. */
    const val KEY_ALIAS: String = "companion_guard"

    fun create(context: Context, onError: (Exception) -> Unit): EncryptedGuardStore = EncryptedGuardStore(
        // noBackupFilesDir: the home is personal, and the ciphertext is useless without this device's key.
        store = AtomicFileReminderBlobStore(File(context.noBackupFilesDir, "guard.bin")),
        cipher = AesGcmHistoryCipher(KeystoreHistoryKeySource(KEY_ALIAS)),
        onError = onError,
    )
}
