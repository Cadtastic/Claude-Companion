package dev.companion.data.history

import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** In-memory stand-in for the Keystore key. */
class SoftwareKeySource : HistoryKeySource {
    private var current: SecretKey? = null

    /** Simulates a locked or broken Keystore. */
    var available: Boolean = true

    /** What a broken Keystore throws; Android often throws a runtime ProviderException. */
    var failure: () -> Exception = { GeneralSecurityException("key unavailable") }

    override fun key(): SecretKey {
        if (!available) throw failure()
        return current ?: KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { current = it }
    }

    override fun destroy() {
        current = null
    }
}
