package dev.companion.data.panic

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class Pbkdf2PinHasherTest {
    private val hasher = Pbkdf2PinHasher(iterations = 1_000)

    @Test
    fun `matches only the same pin`() {
        val hash = hasher.hash("2468")

        assertTrue(hasher.matches("2468", hash))
        assertFalse(hasher.matches("2469", hash))
        assertFalse(hasher.matches("", hash))
    }

    @Test
    fun `every hash has its own salt`() {
        assertNotEquals(hasher.hash("2468"), hasher.hash("2468"))
    }
}
