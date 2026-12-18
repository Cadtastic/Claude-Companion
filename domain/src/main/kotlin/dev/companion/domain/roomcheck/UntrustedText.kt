package dev.companion.domain.roomcheck

/**
 * Cleans text a device or network chose (SSIDs, mDNS and SSDP names) before
 * it goes into a prompt: one line, no control, separator or bidi characters,
 * and no quote marks that could fake the end of a quoted name.
 */
internal object UntrustedText {
    private val QUOTES = setOf('"', '\u201C', '\u201D', '\u201E', '\u201F', '\uFF02', '\u00AB', '\u00BB', '`')

    /** Runs of 6+ hex digits, with or without `:`/`-`, as found in MAC-derived names (`ESP_A1B2C3`). */
    private val MAC_LIKE = Regex("(?i)(?<![0-9a-f])[0-9a-f]{2}(?:[:-]?[0-9a-f]{2}){2,}(?![0-9a-f])")

    fun oneLine(text: String, maxChars: Int): String = buildString {
        for (char in text) {
            when {
                Character.isWhitespace(char) || Character.isSpaceChar(char) -> append(' ')
                Character.getType(char).toByte() in DROPPED -> Unit
                char in QUOTES -> append('\'')
                else -> append(char)
            }
        }
    }.replace(Regex(" {2,}"), " ").trim().take(maxChars)

    /** Hides MAC-like runs, so a name derived from a hardware address can't carry it out. */
    fun withoutHardwareIds(text: String): String = MAC_LIKE.replace(text, "#")

    private val DROPPED =
        setOf(
            Character.CONTROL,
            Character.FORMAT,
            Character.LINE_SEPARATOR,
            Character.PARAGRAPH_SEPARATOR,
            Character.SURROGATE,
            Character.PRIVATE_USE,
            Character.UNASSIGNED,
        )
}
