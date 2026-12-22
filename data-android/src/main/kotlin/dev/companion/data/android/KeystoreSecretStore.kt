package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.domain.port.ApiKeyState
import dev.companion.domain.port.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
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

    // Tells whether ciphertext is stored, not whether it still decrypts: apiKey() drops it when it doesn't.
    // Failed reads are retried quietly first, so a passing error doesn't show first-run setup over a saved key.
    override val keyState: Flow<ApiKeyState> =
        dataStore.data
            .map { stored ->
                when {
                    stored[API_KEY] != null -> ApiKeyState.SAVED
                    stored[SKIPPED] == true -> ApiKeyState.SKIPPED
                    else -> ApiKeyState.UNDECIDED
                }
            }.retryWhen { e, attempt ->
                if (e is IOException) {
                    if (attempt >= QUIET_READ_RETRIES) emit(ApiKeyState.UNDECIDED)
                    delay(READ_RETRY_MS)
                    true
                } else {
                    false
                }
            }.distinctUntilChanged()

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
        dataStore.edit {
            it[API_KEY] = encrypted
            it.remove(SKIPPED)
        }
    }

    override suspend fun skipApiKey() {
        dataStore.edit {
            it.remove(API_KEY)
            it[SKIPPED] = true
        }
    }

    // The choice goes too, so a wipe on duress always ends on the first-run screen (ADR-0023).
    override suspend fun clearApiKey() {
        dataStore.edit {
            it.remove(API_KEY)
            it.remove(SKIPPED)
        }
    }

    private fun encrypt(plain: String): String = sealer.seal(plain)

    private fun decrypt(stored: String): String = sealer.open(stored)

    private companion object {
        const val KEY_ALIAS = "companion_api_key"
        const val READ_RETRY_MS = 1_000L
        const val QUIET_READ_RETRIES = 3L
        val API_KEY = stringPreferencesKey("anthropic_api_key_encrypted")
        val SKIPPED = booleanPreferencesKey("anthropic_api_key_skipped")
    }
}
