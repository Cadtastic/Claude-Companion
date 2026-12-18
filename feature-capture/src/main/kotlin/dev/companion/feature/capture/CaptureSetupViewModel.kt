package dev.companion.feature.capture

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.model.CaptureDestinations
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.CaptureDestinationStore
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the setup form shows. The token is never read back into the form, only whether one is saved. */
data class CaptureSetupState(
    val loaded: Boolean = false,
    val enabledSinks: List<SinkType> = emptyList(),
    val webhookUrl: String = "",
    val token: String = "",
    val tokenSaved: Boolean = false,
    val emailTo: String = "",
    val problem: SetupProblem? = null,
    val saved: Boolean = false,
)

enum class SetupProblem { WEBHOOK_URL, TOKEN, EMAIL, STORAGE }

/**
 * Edits the personal capture destinations (webhook URL and token, email
 * address), which are stored encrypted on the device and never in config.
 * An empty token field keeps the saved token; [forgetToken] removes it.
 */
class CaptureSetupViewModel(private val store: CaptureDestinationStore, private val settings: SettingsRepository) :
    ViewModel() {
    private val mutableState = MutableStateFlow(CaptureSetupState())
    val state: StateFlow<CaptureSetupState> = mutableState.asStateFlow()

    private var savedToken: String? = null

    init {
        viewModelScope.launch {
            val current =
                try {
                    store.destinations.first()
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Keystore unusable right now: start from an empty form rather than crash the launcher.
                    CaptureDestinations()
                }
            savedToken = current.webhookToken
            mutableState.value =
                CaptureSetupState(
                    loaded = true,
                    enabledSinks = settings.settings.first().capture.sinks,
                    webhookUrl = current.webhookUrl.orEmpty(),
                    tokenSaved = current.webhookToken != null,
                    emailTo = current.emailTo.orEmpty(),
                )
        }
    }

    fun onWebhookUrl(value: String) = edit { it.copy(webhookUrl = value) }

    fun onToken(value: String) = edit { it.copy(token = value) }

    fun onEmail(value: String) = edit { it.copy(emailTo = value) }

    fun forgetToken() {
        savedToken = null
        edit { it.copy(token = "", tokenSaved = false) }
    }

    fun save() {
        val form = mutableState.value
        val url = form.webhookUrl.trim().ifEmpty { null }
        val token = form.token.trim().ifEmpty { null } ?: savedToken
        val email = form.emailTo.trim().ifEmpty { null }
        val problem =
            when {
                url != null && !CaptureDestinations.isHttpsUrl(url) -> SetupProblem.WEBHOOK_URL
                token != null && token.any { it == '\n' || it == '\r' } -> SetupProblem.TOKEN
                email != null && !CaptureDestinations.isEmail(email) -> SetupProblem.EMAIL
                else -> null
            }
        if (problem != null) {
            mutableState.update { it.copy(problem = problem, saved = false) }
            return
        }
        // A token without a webhook is meaningless; drop it with the URL.
        val destinations = CaptureDestinations(url, token.takeIf { url != null }, email)
        viewModelScope.launch {
            try {
                store.save(destinations)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                mutableState.update { it.copy(problem = SetupProblem.STORAGE, saved = false) }
                return@launch
            }
            savedToken = destinations.webhookToken
            mutableState.update {
                it.copy(token = "", tokenSaved = savedToken != null, problem = null, saved = true)
            }
        }
    }

    private fun edit(change: (CaptureSetupState) -> CaptureSetupState) {
        mutableState.update { change(it).copy(problem = null, saved = false) }
    }
}
