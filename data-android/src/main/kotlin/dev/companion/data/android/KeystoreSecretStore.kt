package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.domain.port.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException

/**
 * Stores the Anthropic API key encrypted with AES-256-GCM under a
 * non-exportable Android Keystore key (docs/configuration.md#secrets).
 *
 * Only ciphertext and IV are written to [dataStore]. The Keystore key never
 * leaves secure hardware, so a copied data directory or backup cannot be
 * decrypted on another device. The DataStore file must be excluded from backups
 * (see the app's backup rules).
 */
class KeystoreSecretStore(private val dataStore: DataStore<Preferences>) : SecretStore {
    // Serialises Keystore access so two first-time callers cannot generate two different keys.
    private val keystoreLock = Mutex()
    private val sealer = KeystoreStringSealer(KEY_ALIAS)

    override suspend fun apiKey(): String? {
        val stored = dataStore.data.first()[API_KEY] ?: return null
        val plain =
            keystoreLock.withLock {
                withContext(Dispatchers.IO) {
                    try {
                        decrypt(stored)
                    } catch (_: GeneralSecurityException) {
                        null
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                }
            }
        // Key invalidated or data damaged (for example after a device reset): drop the unreadable
        // ciphertext so the user is asked for the key again.
        if (plain == null) clearApiKey()
        return plain
    }

    override suspend fun setApiKey(value: String) {
        require(value.isNotBlank()) { "API key must not be blank" }
        val encrypted = keystoreLock.withLock { withContext(Dispatchers.IO) { encrypt(value.trim()) } }
        dataStore.edit { it[API_KEY] = encrypted }
    }

    override suspend fun clearApiKey() {
        dataStore.edit { it.remove(API_KEY) }
    }

    private fun encrypt(plain: String): String = sealer.seal(plain)

    private fun decrypt(stored: String): String = sealer.open(stored)

    private companion object {
        const val KEY_ALIAS = "companion_api_key"
        val API_KEY = stringPreferencesKey("anthropic_api_key_encrypted")
    }
}
