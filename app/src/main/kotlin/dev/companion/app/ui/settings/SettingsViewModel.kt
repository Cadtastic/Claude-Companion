package dev.companion.app.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.display.TextSize
import dev.companion.domain.display.TextSizeState
import dev.companion.domain.mode.DialPosition
import dev.companion.domain.mode.ModeDial
import dev.companion.domain.model.HistorySettings
import dev.companion.domain.port.SettingsRepository
import dev.companion.domain.port.ToolServerStore
import dev.companion.domain.usecase.ClearHistory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

private const val TAG = "Companion"

/** Backs the settings screen: pick a mode by touch, set the text size and clear conversation history. */
@HiltViewModel
class SettingsViewModel
@Inject
constructor(
    settings: SettingsRepository,
    private val modeDial: ModeDial,
    private val clearHistory: ClearHistory,
    private val textSize: TextSize,
    toolServers: ToolServerStore,
) : ViewModel() {
    val dial: StateFlow<DialPosition?> =
        modeDial.position.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val history: StateFlow<HistorySettings?> =
        settings.settings
            .map<_, HistorySettings?> { it.history }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val text: StateFlow<TextSizeState?> =
        textSize.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    /** Saved tool servers stay reachable without an API key, so their tokens can still be removed. */
    val hasToolServers: StateFlow<Boolean> =
        toolServers.servers
            .map { it.isNotEmpty() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), false)

    fun largerText() = changeText { textSize.larger() }

    fun smallerText() = changeText { textSize.smaller() }

    fun defaultText() = changeText { textSize.reset() }

    private fun changeText(change: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                change()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // UI boundary: a storage or config failure leaves the size as it was instead of crashing HOME.
                Log.w(TAG, "Could not change the text size: ${e.javaClass.simpleName}")
            }
        }
    }

    private val mutableClearing = MutableStateFlow(ClearState.IDLE)
    val clearing: StateFlow<ClearState> = mutableClearing.asStateFlow()

    fun selectMode(modeId: String) {
        if (dial.value == null) return
        viewModelScope.launch {
            try {
                modeDial.select(modeId)
            } catch (e: IOException) {
                Log.w(TAG, "Could not save the selected mode", e)
            }
        }
    }

    /** The screen was left: a past result should not greet the next visit. */
    fun dismissClearResult() {
        if (mutableClearing.value != ClearState.CLEARING) mutableClearing.value = ClearState.IDLE
    }

    fun clearHistory() {
        if (mutableClearing.value == ClearState.CLEARING) return
        mutableClearing.value = ClearState.CLEARING
        viewModelScope.launch {
            mutableClearing.value =
                try {
                    clearHistory.invoke()
                    ClearState.CLEARED
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // UI boundary: a storage or Keystore failure must be reported, not crash the HOME app.
                    Log.w(TAG, "Could not clear history: ${e.javaClass.simpleName}")
                    ClearState.FAILED
                }
        }
    }

    enum class ClearState { IDLE, CLEARING, CLEARED, FAILED }

    private companion object {
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
