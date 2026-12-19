package dev.companion.feature.reminders

import dev.companion.domain.model.InterpretFailure
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.ReminderOutcome
import dev.companion.domain.model.ReminderPhase
import dev.companion.domain.model.ReminderTrigger
import dev.companion.domain.model.SpeechError

/* Short, glanceable text for the R1's small screen (ARD §7). */

internal fun ReminderPhase.status(): String = when (this) {
    ReminderPhase.IDLE -> "Hold PTT: \"when I get to…, remind me to…\""
    ReminderPhase.LISTENING -> "Listening…"
    ReminderPhase.WORKING -> "Working on it…"
    ReminderPhase.DONE -> "Done. Press the wheel to clear."
}

internal fun ReminderTrigger.label(): String = when (this) {
    ReminderTrigger.ARRIVE -> "On arrival"
    ReminderTrigger.LEAVE -> "On leaving"
}

internal fun LocationStatus.message(): String? = when (this) {
    LocationStatus.READY -> null
    LocationStatus.NO_PERMISSION -> "Location access is needed to save places and watch them."
    LocationStatus.DISABLED -> "Location is off. Turn it on in Settings › Location."
    LocationStatus.NO_PROVIDER -> "This device has no usable location provider."
}

/** Whether a result is good news, for its colour. */
internal fun ReminderOutcome.isSuccess(): Boolean = this is ReminderOutcome.ReminderSet ||
    this is ReminderOutcome.PlaceSaved ||
    this is ReminderOutcome.PlaceForgotten ||
    this is ReminderOutcome.Cancelled

internal fun ReminderOutcome.message(): String = when (this) {
    is ReminderOutcome.ReminderSet -> {
        val where = if (place.transient) "here" else place.name
        val event = if (reminder.trigger == ReminderTrigger.ARRIVE) "get to $where" else "leave $where"
        "OK. When you $event: ${reminder.text}"
    }
    is ReminderOutcome.PlaceSaved ->
        if (replaced) "Moved ${place.name} to where you are." else "Saved this place as ${place.name}."
    is ReminderOutcome.PlaceForgotten ->
        "Forgot $name" + if (remindersRemoved > 0) " and its $remindersRemoved reminder(s)." else "."
    is ReminderOutcome.Cancelled ->
        when {
            count == 0 -> "No reminders to cancel."
            placeName == null -> "Cancelled $count reminder(s)."
            else -> "Cancelled $count reminder(s) for $placeName."
        }
    is ReminderOutcome.UnknownPlace ->
        if (known.isEmpty()) {
            "No place called \"$name\" yet. Go there and say \"remember this place as $name\"."
        } else {
            "No place called \"$name\". Saved: ${known.joinToString()}."
        }
    is ReminderOutcome.LimitReached ->
        if (places) {
            "You have $limit places, the most allowed. Forget one first."
        } else {
            "You have $limit reminders, the most allowed."
        }
    is ReminderOutcome.LocationUnavailable -> status.message() ?: "Location isn't available."
    ReminderOutcome.NoFix -> "Couldn't get a precise position. Try again near a window or outside."
    ReminderOutcome.Disabled -> "Location reminders are off (config/reminders.json)."
    ReminderOutcome.NotUnderstood -> "Didn't get that. Try \"when I get to the office, remind me to…\"."
    ReminderOutcome.NotSaved -> "Couldn't save on this device. Try again."
    is ReminderOutcome.NotRead -> reason.message()
    ReminderOutcome.NothingHeard -> "Didn't catch that. Hold PTT and try again."
    is ReminderOutcome.Speech -> error.message()
}

private fun InterpretFailure.message(): String = when (this) {
    is InterpretFailure.Llm -> "Claude: " + error.message()
    is InterpretFailure.Refused -> "Claude declined that request."
    InterpretFailure.Unreadable -> "Claude's answer couldn't be read. Try again."
}

private fun LlmError.message(): String = when (this) {
    LlmError.MissingApiKey -> "no API key set"
    LlmError.Unauthorized -> "API key rejected"
    LlmError.RateLimited -> "rate limited"
    LlmError.Overloaded -> "busy"
    LlmError.Network -> "no connection"
    is LlmError.InvalidRequest -> "request rejected"
    is LlmError.Unknown -> "error"
}

private fun SpeechError.message(): String = when (this) {
    SpeechError.MicrophonePermission -> "Allow microphone access in Settings › Apps › Companion"
    SpeechError.MicrophoneUnavailable -> "Microphone busy, try again"
    SpeechError.Disabled -> "Speech input is off (config/speech.json)"
    is SpeechError.ModelNotReady -> "Speech model not ready yet"
    is SpeechError.Engine -> "Speech error: $detail"
    is SpeechError.BlockedHere -> "Microphone is off in ${placeName ?: "a sensitive place"}"
}
