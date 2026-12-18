package dev.companion.app.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.port.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

@HiltViewModel
class ApiKeyViewModel
@Inject
constructor(private val secrets: SecretStore) : ViewModel() {
    sealed interface State {
        data object Idle : State

        data object Saving : State

        data object Saved : State

        data class Error(val message: String) : State
    }

    private val mutableState = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = mutableState.asStateFlow()

    fun save(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            mutableState.value = State.Error("Enter a key first.")
            return
        }
        mutableState.value = State.Saving
        viewModelScope.launch {
            mutableState.value =
                try {
                    secrets.setApiKey(trimmed)
                    State.Saved
                } catch (e: CancellationException) {
                    throw e
                } catch (e: GeneralSecurityException) {
                    State.Error("Could not store the key securely: ${e.javaClass.simpleName}")
                } catch (e: ProviderException) {
                    State.Error("Could not store the key securely: ${e.javaClass.simpleName}")
                } catch (e: IOException) {
                    State.Error("Could not save the key: ${e.javaClass.simpleName}")
                }
        }
    }
}
