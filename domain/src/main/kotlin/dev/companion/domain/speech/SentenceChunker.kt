package dev.companion.domain.speech

/**
 * Turns streamed answer text into sentences for text-to-speech, so speaking can
 * start before the whole answer has arrived (ARD §5, walkie-talkie step 4).
 *
 * Markdown punctuation that a voice would read out literally is removed.
 * Not thread-safe: feed it from one coroutine.
 */
public class SentenceChunker(private val maxChunkLength: Int = DEFAULT_MAX_CHUNK_LENGTH) {
    init {
        require(maxChunkLength > 0) { "maxChunkLength must be positive" }
    }

    private val buffer = StringBuilder()

    /** Adds streamed [text] and returns any sentences it completed, in order. */
    public fun add(text: String): List<String> {
        buffer.append(text)
        val sentences = mutableListOf<String>()
        while (true) {
            val end = sentenceEnd() ?: break
            sentences += buffer.substring(0, end)
            buffer.delete(0, end)
        }
        return sentences.mapNotNull(::speakable)
    }

    /** Returns whatever is left once the stream has ended, and clears the buffer. */
    public fun flush(): String? {
        val rest = buffer.toString()
        buffer.clear()
        return speakable(rest)
    }

    /** Index just past the end of the first complete sentence, or null. */
    private fun sentenceEnd(): Int? {
        for (i in buffer.indices) {
            val c = buffer[i]
            if (c == '\n') return i + 1
            if (c in TERMINATORS && i + 1 < buffer.length && buffer[i + 1].isWhitespace()) return i + 1
        }
        // A very long run without punctuation (a list or code) is spoken at the last space before the limit.
        if (buffer.length >= maxChunkLength) {
            val space = buffer.lastIndexOf(" ", maxChunkLength)
            return if (space > 0) space + 1 else maxChunkLength
        }
        return null
    }

    private fun speakable(raw: String): String? = raw
        .replace(MARKDOWN_LINK) { it.groupValues[1] }
        .replace(MARKDOWN_SYMBOLS, "")
        .replace(WHITESPACE, " ")
        .trim()
        .takeIf { text -> text.any { it.isLetterOrDigit() } }

    public companion object {
        public const val DEFAULT_MAX_CHUNK_LENGTH: Int = 240
        private val TERMINATORS = setOf('.', '!', '?')
        private val MARKDOWN_LINK = Regex("""\[([^\]]*)]\([^)]*\)""")
        private val MARKDOWN_SYMBOLS = Regex("""[*_#`>|~]""")
        private val WHITESPACE = Regex("""\s+""")
    }
}
