package dev.companion.data.devpager

import okio.BufferedSource

/**
 * Reads a GitHub Actions job log as a stream and keeps only what helps
 * explain a failure: the last [lines] lines and any `##[error]` lines before
 * them. Memory stays small however long the log is; reading stops after
 * [maxBytes], and the result then says the log was cut short.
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
        while (true) {
            val raw = source.readUtf8Line() ?: break
            bytes += raw.length + 1
            if (bytes > maxBytes) {
                cut = true
                break
            }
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
                append("Earlier error lines:\n")
                errors.forEach { append(it).append('\n') }
                append("...\n")
            }
            tail.forEach { append(it).append('\n') }
            if (cut) append("(log cut short after ${maxBytes / BYTES_PER_MIB} MiB)\n")
        }.trimEnd()
    }

    companion object {
        const val DEFAULT_MAX_BYTES: Long = 32L * 1024 * 1024
        private const val BYTES_PER_MIB = 1024L * 1024
        private const val MAX_ERROR_LINES = 10
        private const val MAX_LINE_CHARS = 400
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
