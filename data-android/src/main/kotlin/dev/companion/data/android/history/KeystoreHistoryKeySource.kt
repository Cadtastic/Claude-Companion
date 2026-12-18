package dev.companion.data.android.history

import dev.companion.data.android.KeystoreKeys
import dev.companion.data.history.HistoryKeySource
import javax.crypto.SecretKey

/**
 * The history key, held in the Android Keystore under its own alias so
 * clearing history never touches the API key. The key handle is cached; the
 * key material never leaves the Keystore.
 */
class KeystoreHistoryKeySource(private val alias: String = DEFAULT_ALIAS) : HistoryKeySource {
    @Volatile
    private var cached: SecretKey? = null

    override fun key(): SecretKey = cached ?: synchronized(this) {
        cached ?: KeystoreKeys.aesGcmKey(alias).also { cached = it }
    }

    @Synchronized
    override fun destroy() {
        cached = null
        KeystoreKeys.delete(alias)
    }

    companion object {
        const val DEFAULT_ALIAS: String = "companion_history"
    }
}
