package dev.companion.data.android

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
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
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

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

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return encoder.encodeToString(iv) + SEPARATOR + encoder.encodeToString(sealed)
    }

    private fun decrypt(stored: String): String {
        val (ivPart, sealedPart) = stored.split(SEPARATOR, limit = 2).also { require(it.size == 2) }
        val decoder = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, decoder.decode(ivPart)))
        return String(cipher.doFinal(decoder.decode(sealedPart)), Charsets.UTF_8)
    }

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec
                .Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "companion_api_key"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val KEY_SIZE_BITS = 256
        const val SEPARATOR = ":"
        val API_KEY = stringPreferencesKey("anthropic_api_key_encrypted")
    }
}
