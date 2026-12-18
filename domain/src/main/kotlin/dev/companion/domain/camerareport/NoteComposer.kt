package dev.companion.domain.camerareport

import dev.companion.domain.model.CameraHousing
import dev.companion.domain.model.CameraMount
import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.MapNoteDraft
import dev.companion.domain.model.SurveillanceAssessment
import dev.companion.domain.model.SurveillanceKind
import kotlin.math.roundToInt

/**
 * Writes the plain text of a camera note (F15, ADR-0021).
 *
 * OpenStreetMap notes are read by volunteer mappers, so the text is short,
 * specific and honest about how it was made: the person's own words come
 * first, Claude's description is labelled as such, suggested tags come from
 * closed sets rather than free text, and the configured disclosure says an AI
 * assistant helped. No Markdown: notes are plain text.
 */
public object NoteComposer {
    /** Longest spoken comment kept in a note. */
    public const val MAX_COMMENT_LENGTH: Int = 600

    public fun compose(
        assessment: SurveillanceAssessment,
        comment: String,
        accuracyMeters: Float?,
        settings: CameraReportSettings,
    ): String {
        val ownWords = clean(comment, MAX_COMMENT_LENGTH)
        val lines = mutableListOf(headline(assessment.kind))
        accuracyMeters?.let {
            lines += "Reported from where I stood, within about ${it.roundToInt().coerceAtLeast(1)} m of this point."
        }
        if (ownWords.isNotEmpty()) lines += "In my words: $ownWords"
        // No "=" in model text, so nothing in it reads like an OSM tag.
        val description =
            clean(assessment.description.replace('=', ' '), SurveillanceAssessment.MAX_DESCRIPTION_LENGTH)
        if (description.isNotEmpty()) {
            lines += "AI description of my photo (${assessment.confidence.name.lowercase()} confidence): $description"
        }
        if (assessment.isSurveillance) lines += "Suggested tags: " + tags(assessment).joinToString("; ")
        clean(settings.disclosure, MAX_FOOTER).takeIf { it.isNotEmpty() }?.let { lines += it }
        clean(settings.hashtags, MAX_FOOTER).takeIf { it.isNotEmpty() }?.let { lines += it }
        return lines.joinToString("\n").take(MapNoteDraft.MAX_TEXT_LENGTH)
    }

    /** OpenStreetMap tags for the camera, as `key=value`; only from closed sets and a cleaned brand. */
    public fun tags(assessment: SurveillanceAssessment): List<String> = buildList {
        add("man_made=surveillance")
        add(
            when (assessment.kind) {
                SurveillanceKind.ALPR -> "surveillance:type=ALPR"
                else -> "surveillance:type=camera"
            },
        )
        when (assessment.housing) {
            CameraHousing.FIXED -> add("camera:type=fixed")
            CameraHousing.DOME -> add("camera:type=dome")
            CameraHousing.PANNING -> add("camera:type=panning")
            CameraHousing.UNKNOWN -> Unit
        }
        when (assessment.mount) {
            CameraMount.POLE -> add("camera:mount=pole")
            CameraMount.WALL -> add("camera:mount=wall")
            CameraMount.CEILING -> add("camera:mount=ceiling")
            CameraMount.UNKNOWN -> Unit
        }
        assessment.brand?.let { clean(it, SurveillanceAssessment.MAX_BRAND_LENGTH) }?.takeIf { it.isNotEmpty() }?.let {
            add("manufacturer=$it")
        }
    }

    /** One line of plain text: control characters and line breaks become spaces, runs of spaces collapse. */
    public fun clean(text: String, maxLength: Int): String = text
        .map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }
        .joinToString("")
        .replace(WHITESPACE, " ")
        .trim()
        .take(maxLength)
        .trim()

    private fun headline(kind: SurveillanceKind): String = when (kind) {
        SurveillanceKind.ALPR -> "Surveillance camera here: an automatic licence plate reader (ALPR)."
        SurveillanceKind.CAMERA -> "Surveillance camera here (CCTV)."
        SurveillanceKind.NOT_SURVEILLANCE, SurveillanceKind.UNSURE -> "Possible surveillance camera here."
    }

    private val WHITESPACE = Regex("\\s+")
    private const val MAX_FOOTER = 300
}
