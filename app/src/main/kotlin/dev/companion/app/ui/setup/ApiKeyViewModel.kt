package dev.companion.app.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.port.SecretStore
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

/** Adds, replaces or removes the optional Claude API key (ADR-0030). */
@HiltViewModel
class ApiKeyViewModel
@Inject
constructor(private val secrets: SecretStore) : ViewModel() {
    sealed interface State {
        data object Idle : State

        data object Saving : State

        data class Error(val message: String) : State
    }

    private val mutableState = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = mutableState.asStateFlow()

    // Not replayed: this ViewModel outlives the screen, and an old result must not close the next visit.
    private val mutableDone = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** Fires once a key was saved, or the choice to go without one. */
    val done: SharedFlow<Unit> = mutableDone.asSharedFlow()

    fun save(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            mutableState.value = State.Error("Enter a key first.")
            return
        }
        store("save the key") { secrets.setApiKey(trimmed) }
    }

    /** Removes any stored key and uses the launcher without one. */
    fun useWithoutKey() = store("save your choice") { secrets.skipApiKey() }

    /** The screen was left: an old error should not greet the next visit. */
    fun dismissError() {
        if (mutableState.value is State.Error) mutableState.value = State.Idle
    }

    private fun store(what: String, write: suspend () -> Unit) {
        if (mutableState.value == State.Saving) return
        mutableState.value = State.Saving
        viewModelScope.launch {
            mutableState.value =
                try {
                    write()
                    mutableDone.tryEmit(Unit)
                    State.Idle
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GeneralSecurityException) {
                    State.Error("Could not store the key securely: ${e.javaClass.simpleName}")
                } catch (e: ProviderException) {
                    State.Error("Could not store the key securely: ${e.javaClass.simpleName}")
                } catch (e: IOException) {
                    State.Error("Could not $what: ${e.javaClass.simpleName}")
                }
        }
    }
}
