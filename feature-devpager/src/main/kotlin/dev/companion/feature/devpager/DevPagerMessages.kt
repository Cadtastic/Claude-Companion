package dev.companion.feature.devpager

import dev.companion.domain.devpager.AskFailure
import dev.companion.domain.devpager.RepoFailure
import dev.companion.domain.model.CodeHostError
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.SpeechError

/** Short, glanceable messages for the pager (ARD §7). */
internal object DevPagerMessages {
    fun failure(failure: RepoFailure): String {
        val repo = failure.repo.toString()
        return when (failure.error) {
            CodeHostError.NOT_CONFIGURED -> "No token on this device yet: tap Set up."
            CodeHostError.UNAUTHORIZED -> "$repo: token rejected (expired or mistyped?)"
            CodeHostError.FORBIDDEN -> "$repo: the token lacks a permission or this repo"
            CodeHostError.RATE_LIMITED -> "$repo: rate limited, will retry"
            CodeHostError.NOT_FOUND -> "$repo: not found, or the token can't see it"
            CodeHostError.NETWORK -> "$repo: offline"
            CodeHostError.INVALID_DATA -> "$repo: unexpected answer from the server"
        }
    }

    fun ask(failure: AskFailure): String = when (failure) {
        is AskFailure.Speech -> failure.error.message()
        is AskFailure.Llm -> "Claude: ${failure.error.message()}"
        AskFailure.Refused -> "Claude declined to answer"
        AskFailure.Empty -> "No answer came back"
    }

    private fun LlmError.message(): String = when (this) {
        LlmError.MissingApiKey -> "no API key set"
        LlmError.Unauthorized -> "API key rejected"
        LlmError.RateLimited -> "rate limited"
        LlmError.Overloaded -> "busy, try again soon"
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
}
