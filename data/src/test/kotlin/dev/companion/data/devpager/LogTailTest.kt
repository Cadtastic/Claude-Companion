package dev.companion.data.devpager

import okio.Buffer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LogTailTest {
    private fun source(text: String) = Buffer().writeUtf8(text)

    @Test
    fun `keeps the last lines without timestamps or colour codes`() {
        val log = (1..5).joinToString("\n") { "\uFEFF2026-12-18T08:00:0$it.123Z \u001B[31mstep $it\u001B[0m" }

        assertEquals("step 4\nstep 5", LogTail(2).read(source(log)))
    }

    @Test
    fun `keeps earlier error lines that scrolled out of the tail`() {
        val log = "##[error]first\nok 1\n##[error]second\nok 2\nok 3\n"

        assertEquals(
            "Earlier error lines:\n##[error]first\n##[error]second\n...\nok 2\nok 3",
            LogTail(2).read(source(log)),
        )
    }

    @Test
    fun `stops reading after the byte cap and says so`() {
        val log = "x".repeat(100) + "\n" + "y".repeat(100) + "\n" + "z\n"

        val tail = LogTail(5, maxBytes = 150).read(source(log))

        assertTrue(tail.startsWith("x".repeat(100)), tail)
        assertTrue("y".repeat(100) in tail, tail)
        assertTrue("z" !in tail.lines().map { it.trim() }, tail)
        assertTrue("cut short" in tail, tail)
    }

    @Test
    fun `drops control characters and caps long lines`() {
        val tail = LogTail(1).read(source("a\u0007b" + "c".repeat(1_000)))

        assertEquals(240, tail.length)
        assertTrue(tail.startsWith("abc"))
    }

    @Test
    fun `a huge single line is skipped past without holding it`() {
        val log = "start\n" + "x".repeat(1_000_000) + "\nend\n"

        assertEquals("x".repeat(240) + "\nend", LogTail(2).read(source(log)))
    }
}
