package dev.companion.domain.camerareport

import dev.companion.domain.model.CameraReportSettings
import dev.companion.domain.model.IdentifyFailure
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.MapNoteDraft
import dev.companion.domain.model.MapNotesError
import dev.companion.domain.model.MapNotesResult
import dev.companion.domain.model.NearbyNote
import dev.companion.domain.model.PostedNote
import dev.companion.domain.model.SurveillanceAssessment
import dev.companion.domain.port.IdentifyResult
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.MapNotes
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.SurveillanceIdentifier
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first

/** Where the device was when the photo was taken, or why that is unknown. */
public data class ReportLocation(val status: LocationStatus, val fix: LocationFix?) {
    public companion object {
        public fun unavailable(status: LocationStatus): ReportLocation = ReportLocation(status, null)
    }
}

/** What stops a draft from being posted. */
public enum class ReportBlocker {
    /** Reporting is switched off in configuration. */
    DISABLED,

    /** Location permission is missing or location is switched off. */
    NO_LOCATION_ACCESS,

    /** No fix arrived in time. */
    NO_FIX,

    /** The fix is too rough: the note would land in the wrong place. */
    ROUGH_FIX,

    /**
     * Claude is unsure, or thinks it is not a surveillance camera: the person
     * must say what they saw in their own words before it can be posted.
     */
    NEEDS_YOUR_WORDS,
}

/**
 * A camera report waiting for the person: the assessment, where it would be
 * posted, what is already on the map nearby, and the exact note [text].
 */
public data class ReportDraft(
    val assessment: SurveillanceAssessment,
    val location: ReportLocation,
    /**
     * Open notes nearby, looked up only once the person moves to post
     * ([CameraReporter.prepareToPost]); `null` before that or when the lookup failed.
     */
    val nearby: List<NearbyNote>?,
    /** The person's own words, from dictation. */
    val comment: String,
    /** The exact text that would be posted. */
    val text: String,
    val blockers: Set<ReportBlocker>,
) {
    public val canPost: Boolean get() = blockers.isEmpty()

    /** Open notes nearby that already seem to be about a camera: likely the same one. */
    public val nearbyCameraNotes: List<NearbyNote> get() = nearby.orEmpty().filter { it.mentionsCamera }
}

public sealed interface CheckResult {
    public data class Ready(val draft: ReportDraft) : CheckResult

    public data class Failed(val reason: IdentifyFailure) : CheckResult
}

public sealed interface PostResult {
    public data class Posted(val note: PostedNote) : PostResult

    public data class Failed(val error: MapNotesError) : PostResult

    /** Settings changed since the draft was shown, or it was never postable. Nothing was sent; [draft] is current. */
    public data class Blocked(val draft: ReportDraft) : PostResult
}

/**
 * Report a camera (F15, ADR-0021): a photo, Claude's opinion on what it
 * shows, and a public OpenStreetMap note at the person's location, posted only
 * when they confirm the exact text.
 *
 * - Claude gets the photo only. The location goes only to the notes service:
 *   an area around it in [prepareToPost], once the person moves to post, and
 *   the point itself in [post].
 * - The photo is never uploaded to the map and is not kept.
 * - When Claude is unsure, or thinks it is not a surveillance camera, the
 *   person's own words are required: the note must be their report.
 */
public class CameraReporter(
    private val identifier: SurveillanceIdentifier,
    private val notes: MapNotes,
    private val location: LocationSource,
    private val settings: SettingsRepository,
) {
    /** Takes a fix for the report; call it as the photo is taken so both match. */
    public suspend fun locate(): ReportLocation {
        val status = location.status()
        if (status != LocationStatus.READY) return ReportLocation.unavailable(status)
        val timeout = settings.settings.first().cameraReport.fixTimeoutMs
        return ReportLocation(status, location.currentFix(timeout))
    }

    /**
     * Asks Claude about [photo] while [where] is still being worked out, so a
     * slow fix does not hold up the question. Nothing goes to the notes service.
     */
    public suspend fun check(photo: ImageBytes, where: suspend () -> ReportLocation): CheckResult = coroutineScope {
        val current = settings.settings.first()
        val config = current.cameraReport
        val mode = config.modeId?.let(current::mode) ?: current.defaultMode
        val location = async { where() }
        when (val result = identifier.identify(photo, mode, config.maxTokens)) {
            is IdentifyResult.Failed -> {
                location.cancel()
                CheckResult.Failed(result.reason)
            }
            is IdentifyResult.Identified ->
                CheckResult.Ready(draft(result.assessment, location.await(), nearby = null, comment = "", config))
        }
    }

    /** Takes a new fix for [draft], for when the first one was missing or too rough. */
    public suspend fun relocate(draft: ReportDraft): ReportDraft {
        val config = settings.settings.first().cameraReport
        return draft(draft.assessment, locate(), nearby = null, draft.comment, config)
    }

    /**
     * The person moved to post: looks up open notes near the fix so a likely
     * duplicate can be shown before they confirm. Only an area around the fix
     * is sent. A failed lookup leaves [ReportDraft.nearby] null.
     */
    public suspend fun prepareToPost(draft: ReportDraft): ReportDraft {
        if (!draft.canPost) return draft
        val config = settings.settings.first().cameraReport
        return draft.copy(nearby = lookUpNearby(draft.location, config))
    }

    /** Replaces the person's own words in [draft]. */
    public suspend fun withComment(draft: ReportDraft, comment: String): ReportDraft {
        val config = settings.settings.first().cameraReport
        return draft(draft.assessment, draft.location, draft.nearby, comment, config)
    }

    /** Posts [draft]'s text at its location. Only call this after the person confirmed the shown text. */
    public suspend fun post(draft: ReportDraft): PostResult {
        val config = settings.settings.first().cameraReport
        // Re-checked here so a settings change between review and confirm still holds.
        val fresh = draft(draft.assessment, draft.location, draft.nearby, draft.comment, config)
        if (!fresh.canPost || fresh.text != draft.text) return PostResult.Blocked(fresh)
        val fix = draft.location.fix ?: return PostResult.Blocked(fresh)
        return when (val result = notes.create(MapNoteDraft(fix.point, draft.text))) {
            is MapNotesResult.Ok -> PostResult.Posted(result.value)
            is MapNotesResult.Failed -> PostResult.Failed(result.error)
        }
    }

    private suspend fun lookUpNearby(where: ReportLocation, config: CameraReportSettings): List<NearbyNote>? {
        val fix = where.fix ?: return null
        if (fix.accuracyMeters > config.maxFixAccuracyMeters) return null
        return when (val result = notes.openNotesNear(fix.point, config.nearbyRadiusMeters)) {
            is MapNotesResult.Ok -> result.value
            is MapNotesResult.Failed -> null
        }
    }

    private fun draft(
        assessment: SurveillanceAssessment,
        where: ReportLocation,
        nearby: List<NearbyNote>?,
        comment: String,
        config: CameraReportSettings,
    ): ReportDraft {
        val ownWords = NoteComposer.clean(comment, NoteComposer.MAX_COMMENT_LENGTH)
        val blockers =
            buildSet {
                if (!config.enabled) add(ReportBlocker.DISABLED)
                val fix = where.fix
                when {
                    where.status != LocationStatus.READY -> add(ReportBlocker.NO_LOCATION_ACCESS)
                    fix == null -> add(ReportBlocker.NO_FIX)
                    fix.accuracyMeters > config.maxFixAccuracyMeters -> add(ReportBlocker.ROUGH_FIX)
                }
                if (!assessment.isSurveillance && ownWords.isEmpty()) add(ReportBlocker.NEEDS_YOUR_WORDS)
            }
        val text = NoteComposer.compose(assessment, ownWords, where.fix?.accuracyMeters, config)
        return ReportDraft(assessment, where, nearby, ownWords, text, blockers)
    }
}
