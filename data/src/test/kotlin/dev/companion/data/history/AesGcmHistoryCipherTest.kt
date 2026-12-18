package dev.companion.data.history

import java.security.GeneralSecurityException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

class AesGcmHistoryCipherTest {
    private val keys = SoftwareKeySource()
    private val cipher = AesGcmHistoryCipher(keys)
    private val aad = "conversation/1".toByteArray()

    @Test
    fun `round trips and never repeats ciphertext`() {
        val plain = "hello R1".toByteArray()
        val first = cipher.seal(plain, aad)
        val second = cipher.seal(plain, aad)

        assertContentEquals(plain, cipher.open(first, aad))
        assertFalse(first.contentEquals(second), "a fresh IV per message")
        assertFalse(String(first).contains("hello"), "plaintext must not appear in the payload")
    }

    @Test
    fun `rejects altered data, other associated data and other keys`() {
        val sealed = cipher.seal("secret".toByteArray(), aad)
        val flipped = sealed.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 1).toByte() }

        assertFailsWith<GeneralSecurityException> { cipher.open(flipped, aad) }
        assertFailsWith<GeneralSecurityException> { cipher.open(sealed, "conversation/2".toByteArray()) }
        assertFailsWith<GeneralSecurityException> { AesGcmHistoryCipher(SoftwareKeySource()).open(sealed, aad) }
        assertFailsWith<GeneralSecurityException> { cipher.open(byteArrayOf(9, 9, 9), aad) }
    }

    @Test
    fun `nothing sealed before destroyKey opens after it`() {
        val sealed = cipher.seal("gone".toByteArray(), aad)
        cipher.destroyKey()

        assertFailsWith<GeneralSecurityException> { cipher.open(sealed, aad) }
        assertContentEquals("new".toByteArray(), cipher.open(cipher.seal("new".toByteArray(), aad), aad))
    }
}
