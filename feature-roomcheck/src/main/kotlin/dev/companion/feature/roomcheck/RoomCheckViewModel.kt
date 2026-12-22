package dev.companion.feature.roomcheck

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.RoomReport
import dev.companion.domain.port.ApiKeyStatus
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.hasKeyNow
import dev.companion.domain.roomcheck.ExplainRoomReport
import dev.companion.domain.roomcheck.RunRoomCheck
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the room check screen shows. */
sealed interface RoomCheckState {
    data object Idle : RoomCheckState

    data object Scanning : RoomCheckState

    data class Done(val report: RoomReport, val explanation: Explanation) : RoomCheckState
}

/** Claude's explanation of a finished check. */
sealed interface Explanation {
    /** `explainWithClaude` is off, or there is no API key to ask Claude with. */
    data object Off : Explanation

    data class Streaming(val text: String) : Explanation

    data class Ready(val text: String) : Explanation

    data class Failed(val reason: ExplanationFailure) : Explanation
}

sealed interface ExplanationFailure {
    data class Llm(val error: LlmError) : ExplanationFailure

    data object Refused : ExplanationFailure
}

/**
 * Hotel room check (F18, ADR-0024): press PTT (or tap Check) to scan, then
 * read the findings while Claude explains them. The wheel scrolls.
 *
 * Nothing runs until asked, and nothing keeps running after the check ends,
 * so the check costs no standby battery. Plain constructor injection, like
 * the other features: the app module builds this.
 */
class RoomCheckViewModel(
    hardware: HardwareInput,
    private val runCheck: RunRoomCheck,
    private val explain: ExplainRoomReport,
    private val settings: SettingsRepository,
    private val apiKey: ApiKeyStatus,
) : ViewModel() {
    private val mutableState = MutableStateFlow<RoomCheckState>(RoomCheckState.Idle)
    val state: StateFlow<RoomCheckState> = mutableState.asStateFlow()

    private val mutableScroll = MutableSharedFlow<Int>(extraBufferCapacity = SCROLL_BUFFER)

    /** +1 to scroll down one step, -1 to scroll up. */
    val scrollRequests: SharedFlow<Int> = mutableScroll.asSharedFlow()

    private var visible = false
    private var job: Job? = null

    init {
        viewModelScope.launch {
            hardware.events.collect { event ->
                if (visible) onHardwareEvent(event)
            }
        }
    }

    /** Leaving the screen stops a scan or explanation; coming back starts from a usable state. */
    fun setVisible(isVisible: Boolean) {
        visible = isVisible
        if (!isVisible) stop()
    }

    /** Starts a check; ignored while one is scanning. A new check replaces an explanation still streaming. */
    fun check() {
        if (mutableState.value == RoomCheckState.Scanning) return
        stop()
        job =
            viewModelScope.launch {
                mutableState.value = RoomCheckState.Scanning
                val report = runCheck()
                if (!settings.settings.first().roomCheck.explainWithClaude || !apiKey.hasKeyNow()) {
                    mutableState.value = RoomCheckState.Done(report, Explanation.Off)
                    return@launch
                }
                mutableState.value = RoomCheckState.Done(report, Explanation.Streaming(""))
                explain(report).collect { delta -> onDelta(delta) }
            }
    }

    private fun onDelta(delta: ChatDelta) {
        mutableState.update { current ->
            val done = current as? RoomCheckState.Done ?: return@update current
            val text = (done.explanation as? Explanation.Streaming)?.text.orEmpty()
            val next =
                when (delta) {
                    is ChatDelta.Text -> Explanation.Streaming(text + delta.text)
                    is ChatDelta.Completed -> Explanation.Ready(text)
                    is ChatDelta.Refused -> Explanation.Failed(ExplanationFailure.Refused)
                    is ChatDelta.Failed -> Explanation.Failed(ExplanationFailure.Llm(delta.error))
                    is ChatDelta.ToolActivity -> done.explanation
                }
            done.copy(explanation = next)
        }
    }

    private fun onHardwareEvent(event: HardwareEvent) {
        when (event) {
            HardwareEvent.PttDown -> check()
            HardwareEvent.WheelUp -> mutableScroll.tryEmit(-1)
            HardwareEvent.WheelDown -> mutableScroll.tryEmit(+1)
            else -> Unit
        }
    }

    /** Cancels any work and settles the state, so a cancelled scan never leaves the screen stuck. */
    private fun stop() {
        job?.cancel()
        job = null
        mutableState.update { current ->
            when {
                current == RoomCheckState.Scanning -> RoomCheckState.Idle
                current is RoomCheckState.Done && current.explanation is Explanation.Streaming ->
                    current.copy(explanation = Explanation.Ready(current.explanation.text))
                else -> current
            }
        }
    }

    override fun onCleared() {
        job?.cancel()
    }

    private companion object {
        const val SCROLL_BUFFER = 8
    }
}
