package dev.companion.data.panic

import dev.companion.domain.model.PinHash
import dev.companion.domain.port.PinHasher
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * PBKDF2-HMAC-SHA256 with a random salt per PIN (F17, ADR-0023). The hashes
 * are also sealed with a Keystore key, so this is a second layer: a short PIN
 * can always be brute-forced offline, but only by someone who already
 * defeated the Keystore.
 */
public class Pbkdf2PinHasher(
    private val iterations: Int = DEFAULT_ITERATIONS,
    private val random: SecureRandom = SecureRandom(),
) : PinHasher {
    override fun hash(pin: String): PinHash {
        val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
        return PinHash(salt, derive(pin, salt, iterations), iterations)
    }

    override fun matches(pin: String, hash: PinHash): Boolean =
        MessageDigest.isEqual(derive(pin, hash.salt, hash.iterations), hash.hash)

    private fun derive(pin: String, salt: ByteArray, rounds: Int): ByteArray {
        val chars = pin.toCharArray()
        val spec = PBEKeySpec(chars, salt, rounds, KEY_BITS)
        try {
            return SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
            chars.fill('\u0000')
        }
    }

    public companion object {
        public const val DEFAULT_ITERATIONS: Int = 120_000
        private const val ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val SALT_BYTES = 16
        private const val KEY_BITS = 256
    }
}
