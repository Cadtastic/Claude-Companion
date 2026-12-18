package dev.companion.domain.capture

import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import kotlin.test.Test
import kotlin.test.assertEquals

class CaptureTextTest {
    private val capture =
        Capture(
            id = "c",
            createdAtMillis = 0,
            transcript = "raw words",
            items =
            listOf(
                CaptureItem(CaptureKind.NOTE, "Garden lights", "solar ones"),
                CaptureItem(CaptureKind.TASK, "Buy milk", due = "Friday", tags = listOf("shopping", "home")),
                CaptureItem(CaptureKind.TASK, "Call plumber"),
            ),
        )

    @Test
    fun `subject counts tasks and notes`() {
        assertEquals("Voice capture: 2 tasks, 1 note", CaptureText.subject(capture))
        assertEquals("Voice capture: 1 note", CaptureText.subject(capture.copy(items = capture.items.take(1))))
    }

    @Test
    fun `body lists tasks then notes`() {
        val expected =
            """
            Tasks
            [ ] Buy milk (due Friday)
                #shopping #home
            [ ] Call plumber

            Notes
            - Garden lights
                solar ones

            Transcript
            raw words
            """.trimIndent()
        assertEquals(expected, CaptureText.body(capture, includeTranscript = true))
        assertEquals(expected.substringBefore("\n\nTranscript"), CaptureText.body(capture, includeTranscript = false))
    }
}
