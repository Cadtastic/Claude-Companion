package dev.companion.feature.camerareport

import dev.companion.domain.camerareport.ReportBlocker
import dev.companion.domain.camerareport.ReportDraft
import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.IdentifyFailure
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.MapNotesError
import dev.companion.domain.model.PostedNote
import dev.companion.domain.model.SpeechError
import dev.companion.domain.model.SurveillanceKind

/** Everything the report screen renders (F15). */
data class CameraReportUiState(
    val phase: ReportPhase = ReportPhase.Aiming,
    /** The report under review; kept through listening, confirming, posting and a failed post. */
    val draft: ReportDraft? = null,
    /** Words heard so far while the person holds PTT. */
    val hearing: String = "",
)

/** Where the screen is in its aim, check, review, confirm, post cycle. */
sealed interface ReportPhase {
    /** Viewfinder live: hold PTT to photograph the camera. */
    data object Aiming : ReportPhase

    /** PTT is down: the photo and a location fix are being taken. */
    data object Capturing : ReportPhase

    /** Claude is looking at the photo; open notes nearby are being looked up. */
    data object Checking : ReportPhase

    /** The draft note is shown, exactly as it would be posted. */
    data object Review : ReportPhase

    /** A new location fix is being taken for the draft; the wheel goes back to it. */
    data object Locating : ReportPhase

    /** Open notes near the fix are being looked up before the question; the wheel goes back. */
    data object Preparing : ReportPhase

    /** PTT is held: the person's own words are being recorded. */
    data object Listening : ReportPhase

    /** "Post this publicly?" waits for PTT; the wheel or a timeout goes back. */
    data object Confirming : ReportPhase

    data object Posting : ReportPhase

    data class Posted(val note: PostedNote) : ReportPhase

    data class Failed(val error: ReportError) : ReportPhase
}

sealed interface ReportError {
    data class Camera(val failure: CameraFailure) : ReportError

    data class Identify(val failure: IdentifyFailure) : ReportError

    data class Post(val error: MapNotesError) : ReportError

    data class Speech(val error: SpeechError) : ReportError
}

/** Short, glanceable error text for the small screen (ARD §7). */
fun ReportError.message(): String = when (this) {
    is ReportError.Camera ->
        when (failure) {
            CameraFailure.NO_CAMERA -> "No camera found"
            CameraFailure.NO_PERMISSION -> "Camera permission needed"
            CameraFailure.CAPTURE_FAILED -> "Photo failed, try again"
            CameraFailure.BLOCKED_HERE -> "Camera is off in this sensitive place"
            CameraFailure.PRIVACY_GUARD_NOT_READY -> "Privacy guard not ready, photo not sent"
        }
    is ReportError.Identify ->
        when (val f = failure) {
            is IdentifyFailure.Refused -> "Claude declined to look at this photo"
            IdentifyFailure.Unreadable -> "Couldn't read Claude's answer, try again"
            is IdentifyFailure.Llm ->
                when (f.error) {
                    LlmError.MissingApiKey -> "No API key set"
                    LlmError.Unauthorized -> "API key rejected"
                    LlmError.RateLimited -> "Rate limited, try again soon"
                    LlmError.Overloaded -> "Claude is busy, try again soon"
                    LlmError.Network -> "No connection"
                    is LlmError.InvalidRequest, is LlmError.Unknown -> "Claude couldn't check the photo"
                }
        }
    is ReportError.Post ->
        when (error) {
            MapNotesError.NETWORK ->
                "Connection failed. The note may not have been posted: check the map before trying again."
            MapNotesError.RATE_LIMITED -> "Too many notes from this connection; try later."
            MapNotesError.BLOCKED ->
                "OpenStreetMap won't take an anonymous note here. Post it from an account on openstreetmap.org."
            MapNotesError.REJECTED -> "OpenStreetMap rejected the note."
            MapNotesError.UNAVAILABLE -> "OpenStreetMap is down or read-only; try later."
            MapNotesError.INVALID_DATA -> "Unexpected answer from the notes service; check the settings."
        }
    is ReportError.Speech ->
        when (error) {
            SpeechError.MicrophonePermission -> "Microphone permission needed"
            SpeechError.Disabled -> "Speech is turned off"
            is SpeechError.ModelNotReady -> "Speech model not ready yet"
            SpeechError.MicrophoneUnavailable, is SpeechError.Engine -> "Couldn't hear you, try again"
            is SpeechError.BlockedHere -> "Microphone is off in ${error.placeName ?: "a sensitive place"}"
        }
}

/** What Claude thinks the photo shows, in a few words. */
fun SurveillanceKind.label(): String = when (this) {
    SurveillanceKind.ALPR -> "Licence plate reader (ALPR)"
    SurveillanceKind.CAMERA -> "Surveillance camera"
    SurveillanceKind.NOT_SURVEILLANCE -> "Probably not a surveillance camera"
    SurveillanceKind.UNSURE -> "Can't tell from this photo"
}

/** Why the draft can't be posted yet, and what to do about it. */
fun ReportBlocker.message(): String = when (this) {
    ReportBlocker.DISABLED -> "Reporting is turned off in settings."
    ReportBlocker.NO_LOCATION_ACCESS -> "Location is off or not allowed."
    ReportBlocker.NO_FIX -> "No location yet. Press the wheel to try again."
    ReportBlocker.ROUGH_FIX -> "Location too rough. Step into the open and press the wheel."
    ReportBlocker.NEEDS_YOUR_WORDS -> "Hold PTT and say what you see; Claude isn't sure."
}
