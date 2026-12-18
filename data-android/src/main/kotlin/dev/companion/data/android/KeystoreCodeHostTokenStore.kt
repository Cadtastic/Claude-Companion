package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.domain.model.CodeHostToken
import dev.companion.domain.port.CodeHostTokenStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import java.security.ProviderException

/**
 * Keeps the dev pager's code host token (F8, ADR-0015) like the API key:
 * sealed with AES-256-GCM under its own non-exportable Keystore key, in the
 * secrets DataStore that backups exclude.
 */
class KeystoreCodeHostTokenStore(private val dataStore: DataStore<Preferences>) : CodeHostTokenStore {
    private val sealer = KeystoreStringSealer(KEY_ALIAS)
    private val keystoreLock = Mutex()

    override suspend fun get(): CodeHostToken? {
        val stored = dataStore.data.first()[TOKEN] ?: return null
        val opened =
            try {
                keystoreLock.withLock {
                    withContext(Dispatchers.IO) {
                        try {
                            sealer.open(stored)
                        } catch (_: GeneralSecurityException) {
                            null
                        } catch (_: IllegalArgumentException) {
                            null
                        }
                    }
                }
            } catch (_: ProviderException) {
                // Keystore temporarily unavailable: report no token now, keep the data for later.
                return null
            }
        val token =
            opened?.let {
                try {
                    CodeHostToken(it)
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
        // Unreadable (key invalidated or data damaged): forget it, so the user is asked again.
        if (token == null) clear()
        return token
    }

    override suspend fun set(token: CodeHostToken) {
        val sealed = keystoreLock.withLock { withContext(Dispatchers.IO) { sealer.seal(token.value) } }
        dataStore.edit { it[TOKEN] = sealed }
    }

    override suspend fun clear() {
        dataStore.edit { it.remove(TOKEN) }
    }

    private companion object {
        const val KEY_ALIAS = "companion_code_host_token"
        val TOKEN = stringPreferencesKey("code_host_token_encrypted")
    }
}
