package dev.companion.app.ui.debug

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.ChatDelta
import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.LlmError
import dev.companion.domain.model.Message
import dev.companion.domain.motion.MotionGestures
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.NotificationSilencer
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.usecase.AskClaude
import dev.companion.hardware.AndroidKeyInputSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/**
 * Backs the M2 debug screen: shows normalised hardware events, the raw key code
 * of any physical button (for building a device key map), the resolved
 * settings, and a one-tap Claude round trip to check the API key.
 */
@HiltViewModel
class DebugViewModel
@Inject
constructor(
    hardware: HardwareInput,
    keys: AndroidKeyInputSource,
    settings: SettingsRepository,
    private val simulator: SimulatedButtonSource,
    private val askClaude: AskClaude,
    gestures: MotionGestures,
    private val silencer: NotificationSilencer,
) : ViewModel() {
    private val mutableEvents = MutableStateFlow<List<String>>(emptyList())
    val events: StateFlow<List<String>> = mutableEvents.asStateFlow()

    private val mutableLastRawKey = MutableStateFlow<String?>(null)
    val lastRawKey: StateFlow<String?> = mutableLastRawKey.asStateFlow()

    val settings: StateFlow<CompanionSettings?> =
        settings.settings
            .map<CompanionSettings, CompanionSettings?> { it }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private val mutableClaude = MutableStateFlow(ClaudeCheck())
    val claude: StateFlow<ClaudeCheck> = mutableClaude.asStateFlow()

    private val mutableDndAccess = MutableStateFlow(silencer.hasAccess())

    /** Live motion gesture state (F4), for tuning config/gestures.json on the device. */
    val motion: StateFlow<MotionStatus> =
        combine(gestures.sensing, gestures.posture, gestures.quiet, mutableDndAccess) { sensing, posture, quiet, dnd ->
            MotionStatus(sensing, posture?.name?.lowercase(), quiet, dnd)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), MotionStatus())

    private val conversationId = "debug-${UUID.randomUUID()}"
    private var claudeJob: Job? = null

    init {
        viewModelScope.launch {
            hardware.events.collect { event ->
                mutableEvents.update { (listOf(event.toString()) + it).take(MAX_EVENTS) }
            }
        }
        viewModelScope.launch {
            keys.rawKeys.collect { key ->
                if (key.action == ButtonInput.Action.DOWN) mutableLastRawKey.value = "${key.name} (${key.code})"
            }
        }
        viewModelScope.launch {
            gestures.pickUps.collect { mutableEvents.update { (listOf("PickedUp") + it).take(MAX_EVENTS) } }
        }
    }

    fun requestDndAccess() = silencer.requestAccess()

    /** Re-reads Do Not Disturb access, for example after returning from system settings. */
    fun refreshDndAccess() {
        mutableDndAccess.value = silencer.hasAccess()
    }

    data class MotionStatus(
        val sensing: Boolean = false,
        val posture: String? = null,
        val quiet: Boolean = false,
        val dndAccess: Boolean = false,
    )

    fun press(button: Button, action: ButtonInput.Action) = simulator.press(button, action)

    fun click(button: Button) = simulator.click(button)

    fun pingClaude() {
        claudeJob?.cancel()
        mutableClaude.value = ClaudeCheck(running = true)
        claudeJob =
            viewModelScope.launch {
                askClaude(conversationId, Message.user(PING_PROMPT)).collect { delta ->
                    mutableClaude.update { it.apply(delta) }
                }
            }
    }

    data class ClaudeCheck(val running: Boolean = false, val text: String = "", val status: String? = null) {
        fun apply(delta: ChatDelta): ClaudeCheck = when (delta) {
            is ChatDelta.Text -> copy(text = text + delta.text)
            is ChatDelta.Completed ->
                copy(
                    running = false,
                    status =
                    "OK" + (delta.usage?.let { " · ${it.outputTokens} tokens" } ?: ""),
                )
            is ChatDelta.Refused -> copy(
                running = false,
                status =
                "Declined" + (delta.category?.let { " ($it)" } ?: ""),
            )
            is ChatDelta.Failed -> copy(running = false, status = delta.error.toMessage())
            is ChatDelta.ToolActivity -> this
        }
    }

    private companion object {
        const val MAX_EVENTS = 8
        const val STOP_TIMEOUT_MS = 5_000L
        const val PING_PROMPT = "Say hello in five words or fewer."
    }
}

/** Short, glanceable error text for the small screen (ARD §7). */
internal fun LlmError.toMessage(): String = when (this) {
    LlmError.MissingApiKey -> "No API key set"
    LlmError.Unauthorized -> "API key rejected"
    LlmError.RateLimited -> "Rate limited, try again soon"
    LlmError.Overloaded -> "Claude is busy, try again soon"
    LlmError.Network -> "No connection"
    is LlmError.InvalidRequest -> "Request rejected: $detail"
    is LlmError.Unknown -> "Error: $detail"
}
