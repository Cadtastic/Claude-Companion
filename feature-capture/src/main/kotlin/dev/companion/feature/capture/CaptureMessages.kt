package dev.companion.feature.capture

import dev.companion.domain.model.CaptureError
import dev.companion.domain.model.CapturePhase
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.OrganizeFailure
import dev.companion.domain.model.SinkOutcome
import dev.companion.domain.model.SinkReport
import dev.companion.domain.model.SinkType
import dev.companion.domain.model.SpeechError

/* Short, glanceable text for the R1's small screen (ARD §7). */

internal fun CapturePhase.status(): String = when (this) {
    CapturePhase.IDLE -> "Hold PTT and ramble"
    CapturePhase.LISTENING -> "Listening…"
    CapturePhase.ORGANIZING -> "Organizing…"
    CapturePhase.SENDING -> "Sending…"
    CapturePhase.DONE -> "Captured. Press the wheel to clear."
}

internal fun CaptureError.message(): String = when (this) {
    CaptureError.NothingHeard -> "Didn't catch that. Hold PTT and try again."
    is CaptureError.Speech -> error.message()
    is CaptureError.NotOrganized -> "Saved as one note: " + reason.message()
    CaptureError.KeptOnDevice -> "Couldn't send it. Kept on this device."
    CaptureError.NotDelivered -> "Not saved anywhere. Copy it down now."
    CaptureError.Queued -> "No connection. Saved; it goes out once you're back online."
}

private fun OrganizeFailure.message(): String = when (this) {
    is OrganizeFailure.Llm -> error.message()
    is OrganizeFailure.Refused -> "Claude declined to organize it"
    OrganizeFailure.Unreadable -> "Claude's answer couldn't be read"
}

private fun LlmError.message(): String = when (this) {
    LlmError.MissingApiKey -> "no API key set"
    LlmError.Unauthorized -> "API key rejected"
    LlmError.RateLimited -> "rate limited"
    LlmError.Overloaded -> "Claude is busy"
    LlmError.Network -> "no connection"
    is LlmError.InvalidRequest -> "request rejected"
    is LlmError.Unknown -> "Claude error"
}

private fun SpeechError.message(): String = when (this) {
    SpeechError.MicrophonePermission -> "Allow microphone access in Settings › Apps › Companion"
    SpeechError.MicrophoneUnavailable -> "Microphone busy, try again"
    SpeechError.Disabled -> "Speech input is off (config/speech.json)"
    is SpeechError.ModelNotReady -> "Speech model not ready yet"
    is SpeechError.Engine -> "Speech error: $detail"
    is SpeechError.BlockedHere -> "Microphone is off in ${placeName ?: "a sensitive place"}"
}

internal fun SinkReport.message(): String {
    val name =
        when (sink) {
            SinkType.LOCAL -> "This device"
            SinkType.WEBHOOK -> "Webhook"
            SinkType.EMAIL -> "Email"
        }
    val result =
        when (val outcome = outcome) {
            SinkOutcome.Delivered -> if (sink == SinkType.EMAIL) "draft opened" else "saved"
            SinkOutcome.NotConfigured -> "not set up (Setup)"
            is SinkOutcome.Failed -> "failed: ${outcome.detail}"
        }
    return "$name: $result"
}
