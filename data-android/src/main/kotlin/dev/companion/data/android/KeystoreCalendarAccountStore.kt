package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.port.CalendarAccountStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.ProviderException

/**
 * Keeps the dock's calendar account (F6) like the API key: one JSON document
 * sealed with AES-256-GCM under its own non-exportable Keystore key, in the
 * secrets DataStore that backups exclude. Private calendar URLs carry access
 * tokens, so the URL is sealed too, not only the password.
 */
class KeystoreCalendarAccountStore(private val dataStore: DataStore<Preferences>) : CalendarAccountStore {
    private val sealer = KeystoreStringSealer(KEY_ALIAS)
    private val keystoreLock = Mutex()

    override suspend fun get(): CalendarAccount? {
        val stored = dataStore.data.first()[ACCOUNT] ?: return null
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
                // Keystore temporarily unavailable: report no account now, keep the data for later.
                return null
            }
        val account = opened?.let(::decode)
        // Unreadable (key invalidated or data damaged): forget it, so the user is asked again.
        if (account == null) clear()
        return account
    }

    override suspend fun set(account: CalendarAccount) {
        val sealed = keystoreLock.withLock { withContext(Dispatchers.IO) { sealer.seal(encode(account)) } }
        dataStore.edit { it[ACCOUNT] = sealed }
    }

    override suspend fun clear() {
        dataStore.edit { it.remove(ACCOUNT) }
    }

    private fun encode(account: CalendarAccount): String = JSONObject()
        .put(URL, account.url)
        .put(USERNAME, account.username ?: JSONObject.NULL)
        .put(PASSWORD, account.password ?: JSONObject.NULL)
        .toString()

    private fun decode(json: String): CalendarAccount? = try {
        val obj = JSONObject(json)
        CalendarAccount(
            url = obj.getString(URL),
            username = obj.optStringOrNull(USERNAME),
            password = obj.optStringOrNull(PASSWORD),
        )
    } catch (_: JSONException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun JSONObject.optStringOrNull(name: String): String? = if (isNull(name)) null else optString(name)

    private companion object {
        const val KEY_ALIAS = "companion_calendar_account"
        val ACCOUNT = stringPreferencesKey("calendar_account_encrypted")
        const val URL = "url"
        const val USERNAME = "username"
        const val PASSWORD = "password"
    }
}
