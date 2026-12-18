package dev.companion.data.android

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Seals short strings with AES-256-GCM under a non-exportable Keystore key,
 * as `base64(iv):base64(ciphertext+tag)`. One alias per purpose, so clearing
 * one secret never affects another.
 */
internal class KeystoreStringSealer(private val alias: String) {
    fun seal(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, KeystoreKeys.aesGcmKey(alias))
        val iv = cipher.iv
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val encoder = Base64.getEncoder()
        return encoder.encodeToString(iv) + SEPARATOR + encoder.encodeToString(sealed)
    }

    /**
     * @throws GeneralSecurityException when the key is gone or the value was altered.
     * @throws IllegalArgumentException when [stored] is not in the sealed format.
     */
    fun open(stored: String): String {
        val (ivPart, sealedPart) = stored.split(SEPARATOR, limit = 2).also { require(it.size == 2) }
        val decoder = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            KeystoreKeys.aesGcmKey(alias),
            GCMParameterSpec(GCM_TAG_BITS, decoder.decode(ivPart)),
        )
        return String(cipher.doFinal(decoder.decode(sealedPart)), Charsets.UTF_8)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_TAG_BITS = 128
        const val SEPARATOR = ":"
    }
}
