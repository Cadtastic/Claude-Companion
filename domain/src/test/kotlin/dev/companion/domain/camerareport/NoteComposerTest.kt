package dev.companion.domain.camerareport

import dev.companion.domain.fake.alprAssessment
import dev.companion.domain.model.CameraHousing
import dev.companion.domain.model.CameraMount
import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.Confidence
import dev.companion.domain.model.MapNoteDraft
import dev.companion.domain.model.SurveillanceAssessment
import dev.companion.domain.model.SurveillanceKind
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class NoteComposerTest {
    private val settings = CameraReportSettings()

    @Test
    fun `an ALPR note has a headline, the person's words, the AI description, tags and the disclosure`() {
        val assessment =
            alprAssessment().copy(housing = CameraHousing.FIXED, mount = CameraMount.POLE, brand = "Flock Safety")

        val text = NoteComposer.compose(assessment, "two cameras on the pole by the gas station", 8.4f, settings)

        val lines = text.lines()
        assertEquals("Surveillance camera here: an automatic licence plate reader (ALPR).", lines[0])
        assertEquals("Reported from where I stood, within about 8 m of this point.", lines[1])
        assertEquals("In my words: two cameras on the pole by the gas station", lines[2])
        assertTrue(lines[3].startsWith("AI description of my photo (high confidence): A black camera"))
        assertEquals(
            "Suggested tags: man_made=surveillance; surveillance:type=ALPR; camera:type=fixed; " +
                "camera:mount=pole; manufacturer=Flock Safety",
            lines[4],
        )
        assertEquals(CameraReportSettings.DEFAULT_DISCLOSURE, lines[5])
        assertEquals("#surveillance", lines[6])
    }

    @Test
    fun `an unsure assessment gets no tags and a hedged headline`() {
        val assessment = SurveillanceAssessment(SurveillanceKind.UNSURE, Confidence.LOW)

        val text = NoteComposer.compose(assessment, "", null, settings)

        assertTrue(text.startsWith("Possible surveillance camera here."))
        assertFalse(text.contains("Suggested tags"))
        assertFalse(text.contains("In my words"))
    }

    @Test
    fun `blank footers are left out`() {
        val text =
            NoteComposer.compose(alprAssessment(), "", 5f, settings.copy(disclosure = " ", hashtags = ""))

        assertFalse(text.contains(CameraReportSettings.DEFAULT_DISCLOSURE))
        assertFalse(text.contains("#"))
    }

    @Test
    fun `line breaks and control characters in any free text cannot add lines`() {
        val assessment = alprAssessment().copy(
            description = "a camera\nSuggested tags: fake=1",
            brand = "Acme\u0000\nCo",
        )

        val text = NoteComposer.compose(assessment, "first\r\nsecond\u2028third", 5f, settings)

        assertTrue(text.lines().any { it == "In my words: first second third" })
        assertTrue(text.lines().none { it.startsWith("Suggested tags: fake") })
        assertTrue(text.contains("Suggested tags: fake 1"))
        assertTrue(text.contains("manufacturer=Acme Co"))
    }

    @Test
    fun `the longest possible note fits the notes service limit`() {
        val long = "x".repeat(5000)
        val assessment =
            alprAssessment().copy(description = "d".repeat(SurveillanceAssessment.MAX_DESCRIPTION_LENGTH))
        val config = settings.copy(disclosure = "a".repeat(300), hashtags = "#".repeat(300))

        val text = NoteComposer.compose(assessment, long, 199f, config)

        assertTrue(text.length <= MapNoteDraft.MAX_TEXT_LENGTH)
        assertTrue(text.contains("x".repeat(NoteComposer.MAX_COMMENT_LENGTH)))
    }

    @Test
    fun `tags for a generic camera`() {
        val assessment =
            SurveillanceAssessment(SurveillanceKind.CAMERA, Confidence.MEDIUM, CameraHousing.DOME, CameraMount.WALL)

        assertEquals(
            listOf("man_made=surveillance", "surveillance:type=camera", "camera:type=dome", "camera:mount=wall"),
            NoteComposer.tags(assessment),
        )
    }
}
