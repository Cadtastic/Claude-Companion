package dev.companion.data.android

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals short strings with AES-256-GCM under the non-exportable Keystore key
 * [alias]. The sealed form is `base64(iv):base64(ciphertext)`. Blocking; call
 * it off the main thread.
 */
internal class KeystoreSealer(private val alias: String) {
    fun seal(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, KeystoreKeys.aesGcmKey(alias))
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return encoder.encodeToString(cipher.iv) + SEPARATOR + encoder.encodeToString(sealed)
    }

    /**
     * The plain text, or `null` when the key was invalidated or the data is damaged.
     * Transient Keystore failures still throw [java.security.ProviderException], so callers
     * do not delete data that may be readable again later.
     */
    fun open(sealed: String): String? = try {
        val (ivPart, sealedPart) = sealed.split(SEPARATOR, limit = 2).also { require(it.size == 2) }
        val decoder = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            KeystoreKeys.aesGcmKey(alias),
            GCMParameterSpec(GCM_TAG_BITS, decoder.decode(ivPart)),
        )
        String(cipher.doFinal(decoder.decode(sealedPart)), Charsets.UTF_8)
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val SEPARATOR = ":"
    }
}
