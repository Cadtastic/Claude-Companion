package dev.companion.feature.look

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.mode.ModeDial
import dev.companion.domain.model.CameraException
import dev.companion.domain.model.CameraFailure
import dev.companion.domain.model.CameraPosition
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.ImageBytes
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.LookSettings
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.network.OfflineQueue
import dev.companion.domain.port.CameraMotor
import dev.companion.domain.port.CameraPort
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.usecase.DescribeImage
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * Look (F2): point the camera, press PTT, and ask Claude about what it sees.
 *
 * - PTT down takes the photo straight away, so the frame matches the moment
 *   of the press; PTT up sends it with the selected question.
 * - While aiming, the wheel picks the question; once an answer is shown, the
 *   wheel scrolls it and a wheel press returns to aiming.
 * - Answers use the mode named by `look.modeId`, or else the mode picked on
 *   the mode dial (F3).
 * - Offline (F7, ADR-0018), the photo and question go to the [queue] and
 *   are asked once back online; the answer then shows on the walkie-talkie
 *   screen.
 * - Input, camera and motor are only live between [start] and [stop], which
 *   the screen ties to its own visibility, so the camera is never open behind
 *   another screen.
 *
 * Plain constructor injection: the app's composition root builds this, so
 * the feature module has no DI framework dependency.
 */
class LookViewModel(
    private val camera: CameraPort,
    private val motor: CameraMotor,
    private val hardware: HardwareInput,
    private val settings: SettingsRepository,
    private val modeDial: ModeDial,
    private val describeImage: DescribeImage,
    private val queue: OfflineQueue? = null,
    private val newConversationId: () -> String = { "look-${UUID.randomUUID()}" },
) : ViewModel() {
    private val mutableState = MutableStateFlow(LookUiState(prompts = LookSettings.DEFAULT_PROMPTS))
    val state: StateFlow<LookUiState> = mutableState.asStateFlow()

    private val mutableScroll = MutableSharedFlow<Int>(extraBufferCapacity = SCROLL_BUFFER)

    /** +1 to scroll the answer down one step, -1 to scroll up. */
    val scrollRequests: SharedFlow<Int> = mutableScroll.asSharedFlow()

    private var look = LookSettings()
    private var modeId: String? = null
    private var conversationId = newConversationId()
    private var sessionJob: Job? = null
    private var pendingImage: Deferred<ImageBytes>? = null
    private var askJob: Job? = null

    init {
        viewModelScope.launch {
            combine(settings.settings, modeDial.position) { current, dial ->
                current.look to (current.look.modeId?.let(current::mode) ?: dial.mode)
            }.collect { (lookSettings, mode) ->
                look = lookSettings
                modeId = mode.id
                mutableState.update {
                    it.copy(
                        prompts = look.prompts,
                        selectedIndex = it.selectedIndex.coerceIn(0, look.prompts.lastIndex),
                        modeName = mode.name,
                    )
                }
            }
        }
    }

    /** The screen became visible: raise the camera, open it and listen to the buttons. */
    fun start() {
        if (sessionJob?.isActive == true) return
        conversationId = newConversationId()
        // Each visit starts fresh: the ViewModel outlives the screen, the last answer should not.
        mutableState.update { it.copy(phase = LookPhase.Aiming, answer = "") }
        sessionJob =
            viewModelScope.launch(crashGuard) {
                launch { hardware.events.collect(::onHardwareEvent) }
                try {
                    // Prepare first: in a sensitive place (F16) the camera must not even point out.
                    camera.prepare()
                    motor.move(CameraPosition.RAISED)
                } catch (e: CameraException) {
                    onCameraFailure(e)
                }
            }
    }

    /** The screen is no longer visible: stop listening, close the camera and stow it. */
    fun stop() {
        sessionJob?.cancel()
        sessionJob = null
        cancelWork()
        camera.release()
        mutableState.update { if (it.phase.isBusy()) it.copy(phase = LookPhase.Aiming, answer = "") else it }
        viewModelScope.launch { motor.move(CameraPosition.STOWED) }
    }

    /** Touch equivalent of PTT down. */
    fun shutterDown() = capture()

    /** Touch equivalent of PTT up. */
    fun shutterUp() = ask()

    fun selectPrompt(index: Int) {
        mutableState.update {
            if (index in it.prompts.indices && it.phase == LookPhase.Aiming) it.copy(selectedIndex = index) else it
        }
    }

    /** Back to aiming, dropping the shown answer. */
    fun reset() {
        cancelWork()
        mutableState.update { it.copy(phase = LookPhase.Aiming, answer = "") }
    }

    private fun onHardwareEvent(event: HardwareEvent) {
        when (event) {
            HardwareEvent.PttDown -> capture()
            HardwareEvent.PttUp -> ask()
            HardwareEvent.WheelUp -> wheel(-1)
            HardwareEvent.WheelDown -> wheel(+1)
            HardwareEvent.WheelPress -> reset()
            // Long and double presses belong to other features (for example the Duet handoff).
            HardwareEvent.PttLongPress, HardwareEvent.DoublePtt -> Unit
        }
    }

    private fun wheel(step: Int) {
        val current = mutableState.value
        if (current.phase == LookPhase.Aiming && current.prompts.isNotEmpty()) {
            val next = Math.floorMod(current.selectedIndex + step, current.prompts.size)
            mutableState.update { it.copy(selectedIndex = next) }
        } else {
            mutableScroll.tryEmit(step)
        }
    }

    /** PTT down: take the photo now. A press during an answer interrupts it. */
    private fun capture() {
        cancelWork()
        mutableState.update { it.copy(phase = LookPhase.Capturing, answer = "") }
        pendingImage = viewModelScope.async { camera.capture() }
    }

    /** PTT up: send the photo with the selected question. */
    private fun ask() {
        val image = pendingImage ?: return
        pendingImage = null
        val prompt = mutableState.value.selectedPrompt ?: return
        val modeId = modeId
        askJob =
            viewModelScope.launch(crashGuard) {
                val photo =
                    try {
                        image.await()
                    } catch (e: CameraException) {
                        onCameraFailure(e)
                        return@launch
                    }
                mutableState.update { it.copy(phase = LookPhase.Thinking) }
                if (queue != null && !queue.isOnline()) {
                    // No point waiting for a request to time out: keep the photo for later straight away.
                    keepForLater(photo, prompt.question, modeId) ?: fail(LookError.Claude(LlmError.Network))
                    return@launch
                }
                describeImage(conversationId, photo, prompt.question, modeId).collect { delta ->
                    val lostBeforeAnswer =
                        delta == ChatDelta.Failed(LlmError.Network) && mutableState.value.answer.isEmpty()
                    if (lostBeforeAnswer && keepForLater(photo, prompt.question, modeId) != null) return@collect
                    onDelta(delta)
                }
            }
    }

    /** Queues the question; returns null when the queue is off, full or unavailable. */
    private suspend fun keepForLater(photo: ImageBytes, question: String, modeId: String?): Unit? {
        val message = DescribeImage.message(photo, question)
        val stored = queue?.offerQuestion(conversationId, message, modeId, QuestionOrigin.LOOK) == true
        if (!stored) return null
        mutableState.update { it.copy(phase = LookPhase.Queued) }
        return Unit
    }

    private fun onDelta(delta: ChatDelta) {
        when (delta) {
            is ChatDelta.Text -> mutableState.update { it.copy(answer = it.answer + delta.text) }
            is ChatDelta.Completed -> mutableState.update { it.copy(phase = LookPhase.Answered) }
            is ChatDelta.Refused -> fail(LookError.Declined(delta.category))
            is ChatDelta.Failed -> fail(LookError.Claude(delta.error))
            // Look has no way to ask for approval, so only tools set to run without asking can run here.
            is ChatDelta.ToolActivity -> Unit
        }
    }

    /**
     * Last line of defence for a HOME app: an unexpected camera or driver error
     * shows as a failed photo instead of crashing the launcher into a restart loop.
     */
    private val crashGuard =
        CoroutineExceptionHandler { _, _ -> fail(LookError.Camera(CameraFailure.CAPTURE_FAILED)) }

    private suspend fun onCameraFailure(e: CameraException) {
        fail(LookError.Camera(e.failure))
        // Walked into a sensitive place (F16): turn the camera away again.
        if (e.failure == CameraFailure.BLOCKED_HERE) motor.move(CameraPosition.STOWED)
    }

    private fun fail(error: LookError) {
        mutableState.update { it.copy(phase = LookPhase.Failed(error)) }
    }

    private fun cancelWork() {
        pendingImage?.cancel()
        pendingImage = null
        askJob?.cancel()
        askJob = null
    }

    private fun LookPhase.isBusy(): Boolean = this == LookPhase.Capturing || this == LookPhase.Thinking

    override fun onCleared() {
        camera.release()
    }

    private companion object {
        const val SCROLL_BUFFER = 8
    }
}
