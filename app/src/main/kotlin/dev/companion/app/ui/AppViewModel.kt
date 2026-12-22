package dev.companion.app.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.display.TextSize
import dev.companion.domain.model.DisplaySettings
import dev.companion.domain.motion.MotionGestures
import dev.companion.domain.port.ApiKeyState
import dev.companion.domain.port.SecretStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.io.IOException
import java.security.ProviderException
import javax.inject.Inject

private const val TAG = "Companion"

/** Decides between first-run setup and the main screen, and follows the API key as it is added or removed. */
@HiltViewModel
class AppViewModel
@Inject
constructor(private val secrets: SecretStore, gestures: MotionGestures, textSize: TextSize) :
    ViewModel() {
    sealed interface State {
        data object Loading : State

        /** First run: add an API key, or choose to go without one. */
        data object Setup : State

        /** The launcher itself. Without a key, what needs Claude's API is hidden (ADR-0030). */
        data class Ready(val hasApiKey: Boolean) : State
    }

    /** Picking the device up after a rest (F4): the UI returns to the home card. */
    val pickUps: Flow<Unit> = gestures.pickUps

    /** The launcher's own text size, independent of Android's font size. */
    val textScale: StateFlow<Float> =
        textSize.state
            .map { it.scale }
            // A broken config must not take the HOME app down with it: keep the default size.
            .catch { e -> Log.w(TAG, "Could not read the text size: ${e.javaClass.simpleName}") }
            .stateIn(viewModelScope, SharingStarted.Eagerly, DisplaySettings.DEFAULT_TEXT_SCALE)

    val state: StateFlow<State> =
        flow {
            dropUnreadableKey()
            emitAll(
                secrets.keyState.map { key ->
                    if (key == ApiKeyState.UNDECIDED) State.Setup else State.Ready(key == ApiKeyState.SAVED)
                },
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, State.Loading)

    /** Reading the key removes one that can no longer be decrypted, so setup asks for it again. */
    private suspend fun dropUnreadableKey() {
        try {
            secrets.apiKey()
        } catch (e: IOException) {
            Log.w(TAG, "Could not read the stored API key", e)
        } catch (e: ProviderException) {
            Log.w(TAG, "Keystore unavailable", e)
        }
    }
}
