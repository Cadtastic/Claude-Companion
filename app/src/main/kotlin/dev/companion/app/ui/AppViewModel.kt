package dev.companion.app.ui

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.port.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.ProviderException
import javax.inject.Inject

private const val TAG = "Companion"

/** Decides between first-run setup and the main screen. */
@HiltViewModel
class AppViewModel
@Inject
constructor(private val secrets: SecretStore) : ViewModel() {
    enum class State { Loading, NeedsApiKey, Ready }

    private val mutableState = MutableStateFlow(State.Loading)
    val state: StateFlow<State> = mutableState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch {
            val key =
                try {
                    secrets.apiKey()
                } catch (e: IOException) {
                    Log.w(TAG, "Could not read the stored API key", e)
                    null
                } catch (e: ProviderException) {
                    Log.w(TAG, "Keystore unavailable", e)
                    null
                }
            mutableState.value = if (key.isNullOrBlank()) State.NeedsApiKey else State.Ready
        }
    }

    fun forgetKey() {
        viewModelScope.launch {
            try {
                secrets.clearApiKey()
            } catch (e: IOException) {
                Log.w(TAG, "Could not clear the stored API key", e)
            }
            mutableState.value = State.NeedsApiKey
        }
    }
}
