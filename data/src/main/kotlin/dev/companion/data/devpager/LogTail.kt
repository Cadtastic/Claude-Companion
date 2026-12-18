package dev.companion.data.devpager

import okio.BufferedSource

/**
 * Reads a GitHub Actions job log as a stream and keeps only what helps
 * explain a failure: the last [lines] lines and any `##[error]` lines before
 * them. Memory stays small however long the log or any single line is: lines
 * are read at most [MAX_LINE_BYTES] at a time (the rest of an over-long line is
 * skipped), and reading stops after [maxBytes], which the result then says.
 */
internal class LogTail(private val lines: Int, private val maxBytes: Long = DEFAULT_MAX_BYTES) {
    init {
        require(lines > 0) { "lines must be positive" }
    }

    fun read(source: BufferedSource): String {
        val tail = ArrayDeque<String>(lines)
        val errors = ArrayDeque<String>(MAX_ERROR_LINES)
        var bytes = 0L
        var cut = false
        while (!source.exhausted()) {
            if (bytes >= maxBytes) {
                cut = true
                break
            }
            val (raw, consumed) = nextLine(source)
            bytes += consumed
            val line = clean(raw)
            if (line.isEmpty()) continue
            if (tail.size == lines) {
                val dropped = tail.removeFirst()
                if (dropped.startsWith(ERROR_MARK)) {
                    if (errors.size == MAX_ERROR_LINES) errors.removeFirst()
                    errors.addLast(dropped)
                }
            }
            tail.addLast(line)
        }
        return buildString {
            if (errors.isNotEmpty()) {
                append(EARLIER_ERRORS).append('\n')
                errors.forEach { append(it).append('\n') }
                append("...\n")
            }
            tail.forEach { append(it).append('\n') }
            if (cut) append("(log cut short after ${maxBytes / BYTES_PER_MIB} MiB)\n")
        }.trimEnd()
    }

    /** The next line, at most [MAX_LINE_BYTES] of it, and how many bytes were consumed. */
    private fun nextLine(source: BufferedSource): Pair<String, Long> {
        val newline = source.indexOf(NEWLINE, 0, MAX_LINE_BYTES)
        return when {
            newline != -1L -> {
                val text = source.readUtf8(newline)
                source.skip(1)
                text to newline + 1
            }
            source.request(MAX_LINE_BYTES) -> source.readUtf8(MAX_LINE_BYTES) to MAX_LINE_BYTES + skipLine(source)
            // The last line, without a trailing newline.
            else -> {
                val size = source.buffer.size
                source.readUtf8() to size
            }
        }
    }

    /** Skips the rest of an over-long line, chunk by chunk, and returns the bytes skipped. */
    private fun skipLine(source: BufferedSource): Long {
        var skipped = 0L
        while (skipped < maxBytes) {
            val newline = source.indexOf(NEWLINE, 0, SKIP_CHUNK)
            if (newline != -1L) {
                source.skip(newline + 1)
                return skipped + newline + 1
            }
            if (!source.request(SKIP_CHUNK)) {
                val rest = source.buffer.size
                source.skip(rest)
                return skipped + rest
            }
            source.skip(SKIP_CHUNK)
            skipped += SKIP_CHUNK
        }
        return skipped
    }

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 32L * 1024 * 1024
        const val EARLIER_ERRORS: String = "Earlier error lines:"
        private const val NEWLINE = '\n'.code.toByte()
        private const val MAX_LINE_BYTES = 4_096L
        private const val SKIP_CHUNK = 64L * 1024
        private const val BYTES_PER_MIB = 1024L * 1024
        private const val MAX_ERROR_LINES = 10
        private const val MAX_LINE_CHARS = 240
        private const val ERROR_MARK = "##[error]"

        // Each line starts with an ISO timestamp, sometimes after a byte order mark.
        private val TIMESTAMP = Regex("^\\uFEFF?\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?Z ?")
        private val ANSI = Regex("\\u001B\\[[0-9;?]*[ -/]*[@-~]")

        /** Strips the timestamp and colour codes and caps the length. */
        fun clean(line: String): String = line
            .replace(TIMESTAMP, "")
            .replace(ANSI, "")
            .filter { it == '\t' || !it.isISOControl() }
            .trimEnd()
            .take(MAX_LINE_CHARS)
    }
}
