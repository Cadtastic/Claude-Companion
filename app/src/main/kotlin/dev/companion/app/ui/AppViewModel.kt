package dev.companion.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.port.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Decides between first-run setup and the main screen. */
@HiltViewModel
class AppViewModel
    @Inject
    constructor(
        private val secrets: SecretStore,
    ) : ViewModel() {
        enum class State { Loading, NeedsApiKey, Ready }

        private val mutableState = MutableStateFlow(State.Loading)
        val state: StateFlow<State> = mutableState.asStateFlow()

        init {
            refresh()
        }

        fun refresh() {
            viewModelScope.launch {
                mutableState.value = if (secrets.apiKey().isNullOrBlank()) State.NeedsApiKey else State.Ready
            }
        }

        fun forgetKey() {
            viewModelScope.launch {
                secrets.clearApiKey()
                mutableState.value = State.NeedsApiKey
            }
        }
    }
