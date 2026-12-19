package dev.companion.feature.look

import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.LookPrompt

/** Everything the Look screen renders. */
data class LookUiState(
    val prompts: List<LookPrompt> = emptyList(),
    val selectedIndex: Int = 0,
    val phase: LookPhase = LookPhase.Aiming,
    val answer: String = "",
    /** Name of the mode that answers, shown so the mode is visible on every screen (F3). */
    val modeName: String = "",
) {
    val selectedPrompt: LookPrompt? get() = prompts.getOrNull(selectedIndex)
}

/** Where the Look card is in its aim, capture, ask cycle (F2). */
sealed interface LookPhase {
    /** Viewfinder live; the wheel picks a question. */
    data object Aiming : LookPhase

    /** PTT is down and a still is being taken. */
    data object Capturing : LookPhase

    /** Question sent; [LookUiState.answer] fills in as Claude streams. */
    data object Thinking : LookPhase

    /** The full answer is shown; the wheel scrolls it. */
    data object Answered : LookPhase

    data class Failed(val error: LookError) : LookPhase

    /** Offline: the photo and question are queued and will be asked once back online (F7). */
    data object Queued : LookPhase
}

sealed interface LookError {
    data class Camera(val failure: CameraFailure) : LookError

    data class Claude(val error: LlmError) : LookError

    data class Declined(val category: String?) : LookError
}

/** Short, glanceable error text for the small screen (ARD §7). */
fun LookError.message(): String = when (this) {
    is LookError.Camera ->
        when (failure) {
            CameraFailure.NO_CAMERA -> "No camera found"
            CameraFailure.NO_PERMISSION -> "Camera permission needed"
            CameraFailure.CAPTURE_FAILED -> "Photo failed, try again"
            CameraFailure.BLOCKED_HERE -> "Camera is off in this sensitive place"
            CameraFailure.PRIVACY_GUARD_NOT_READY -> "Privacy guard not ready, photo not sent"
        }
    is LookError.Claude ->
        when (val e = error) {
            LlmError.MissingApiKey -> "No API key set"
            LlmError.Unauthorized -> "API key rejected"
            LlmError.RateLimited -> "Rate limited, try again soon"
            LlmError.Overloaded -> "Claude is busy, try again soon"
            LlmError.Network -> "No connection"
            is LlmError.InvalidRequest -> "Request rejected: ${e.detail}"
            is LlmError.Unknown -> "Error: ${e.detail}"
        }
    is LookError.Declined -> "Claude declined to answer"
}
