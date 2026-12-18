package dev.companion.domain.capture

import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureKind

/** Plain-text rendering of a capture, for email and other text-only sinks. */
public object CaptureText {
    public fun subject(capture: Capture): String {
        val tasks = capture.items.count { it.kind == CaptureKind.TASK }
        val notes = capture.items.size - tasks
        val parts = listOfNotNull(count(tasks, "task"), count(notes, "note"))
        return "Voice capture: ${parts.joinToString(", ")}"
    }

    /** Tasks first as a checklist, then notes, each with its details, due date and tags. */
    public fun body(capture: Capture, includeTranscript: Boolean): String = buildString {
        for (kind in listOf(CaptureKind.TASK, CaptureKind.NOTE)) {
            val items = capture.items.filter { it.kind == kind }
            if (items.isEmpty()) continue
            if (isNotEmpty()) appendLine()
            appendLine(if (kind == CaptureKind.TASK) "Tasks" else "Notes")
            for (item in items) {
                append(if (kind == CaptureKind.TASK) "[ ] " else "- ").append(item.title)
                item.due?.let { append(" (due ").append(it).append(')') }
                appendLine()
                if (item.details.isNotBlank() && item.details != item.title) appendLine("    ${item.details}")
                if (item.tags.isNotEmpty()) appendLine("    #" + item.tags.joinToString(" #"))
            }
        }
        if (includeTranscript) {
            appendLine()
            appendLine("Transcript")
            appendLine(capture.transcript)
        }
    }.trimEnd()

    private fun count(n: Int, noun: String): String? = when (n) {
        0 -> null
        1 -> "1 $noun"
        else -> "$n ${noun}s"
    }
}
