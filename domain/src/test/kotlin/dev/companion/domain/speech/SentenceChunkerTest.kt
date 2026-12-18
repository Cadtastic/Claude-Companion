package dev.companion.domain.speech

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SentenceChunkerTest {
    @Test
    fun `emits sentences as soon as they are complete`() {
        val chunker = SentenceChunker()

        assertEquals(emptyList(), chunker.add("Hello the"))
        assertEquals(listOf("Hello there."), chunker.add("re. How"))
        assertEquals(emptyList(), chunker.add(" are you?"))
        assertEquals("How are you?", chunker.flush())
    }

    @Test
    fun `splits several sentences from one chunk`() {
        val chunker = SentenceChunker()

        assertEquals(listOf("One.", "Two!", "Three?"), chunker.add("One. Two! Three? Fo"))
        assertEquals("Fo", chunker.flush())
    }

    @Test
    fun `does not split decimals`() {
        val chunker = SentenceChunker()

        assertEquals(emptyList(), chunker.add("Pi is 3.14 roughly"))
        assertEquals("Pi is 3.14 roughly", chunker.flush())
    }

    @Test
    fun `newlines end a chunk and markdown is not read out`() {
        val chunker = SentenceChunker()

        val sentences = chunker.add("## Steps\n- **Open** the `app`\n- See [the docs](https://example.com)\n")

        assertEquals(listOf("Steps", "- Open the app", "- See the docs"), sentences)
    }

    @Test
    fun `skips chunks with nothing to say`() {
        val chunker = SentenceChunker()

        assertEquals(emptyList(), chunker.add("---\n\n```\n"))
        assertNull(chunker.flush())
    }

    @Test
    fun `breaks very long runs at a space`() {
        val chunker = SentenceChunker(maxChunkLength = 20)

        val sentences = chunker.add("alpha beta gamma delta epsilon zeta")

        assertTrue(sentences.isNotEmpty())
        assertTrue(sentences.all { it.length <= 20 })
        assertEquals(
            "alpha beta gamma delta epsilon zeta",
            (sentences + listOfNotNull(chunker.flush())).joinToString(" "),
        )
    }
}
