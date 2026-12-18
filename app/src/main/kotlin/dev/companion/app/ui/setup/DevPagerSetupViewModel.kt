package dev.companion.app.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.data.config.ConfigException
import dev.companion.data.config.DevPagerLayer
import dev.companion.data.config.SettingsMerger
import dev.companion.data.config.SettingsOverrideStore
import dev.companion.domain.model.CodeHostToken
import dev.companion.domain.model.DevPagerSettings
import dev.companion.domain.model.RepoRef
import dev.companion.domain.port.CodeHostTokenStore
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.ProviderException
import javax.inject.Inject
import kotlin.coroutines.cancellation.CancellationException

/**
 * Sets up the dev pager (F8): the token goes into the encrypted token store,
 * the repository list into the on-device settings overrides. Neither ever
 * reaches the repo (docs/dev-pager.md).
 */
@HiltViewModel
class DevPagerSetupViewModel
@Inject
constructor(
    private val tokens: CodeHostTokenStore,
    private val overrides: SettingsOverrideStore,
    private val settings: SettingsRepository,
) : ViewModel() {
    data class State(
        val repos: List<RepoRef> = emptyList(),
        val hasToken: Boolean = false,
        val busy: Boolean = true,
        val message: String? = null,
        val error: Boolean = false,
    )

    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    /** Re-reads the saved state. The screen calls it each time it opens, since this ViewModel outlives it. */
    fun refresh() {
        viewModelScope.launch { reload(message = null) }
    }

    /** Saves [reposText] (one `owner/name` per line or comma) and, when not blank, a new [token]. */
    fun save(reposText: String, token: String) {
        val repos =
            try {
                parseRepos(reposText).also {
                    // Validate here: an invalid override would make every setting fall back to the defaults.
                    DevPagerSettings(repos = it)
                }
            } catch (e: IllegalArgumentException) {
                return fail(e.message ?: "Check the repository names.")
            }
        val newToken =
            if (token.isBlank()) {
                null
            } else {
                try {
                    CodeHostToken(token.trim())
                } catch (e: IllegalArgumentException) {
                    return fail("That token looks wrong: ${e.message}")
                }
            }
        run("Saved. The pager refreshes when it next opens.") {
            newToken?.let { tokens.set(it) }
            setRepos(repos)
        }
    }

    fun clearToken() {
        run("Token removed from this device.") { tokens.clear() }
    }

    private fun run(done: String, block: suspend () -> Unit) {
        mutableState.value = mutableState.value.copy(busy = true, message = null, error = false)
        viewModelScope.launch {
            try {
                block()
                reload(done)
            } catch (e: CancellationException) {
                throw e
            } catch (e: GeneralSecurityException) {
                fail("Could not store the token securely: ${e.javaClass.simpleName}")
            } catch (e: ProviderException) {
                fail("Could not store the token securely: ${e.javaClass.simpleName}")
            } catch (e: IOException) {
                fail("Could not save: ${e.javaClass.simpleName}")
            } catch (e: ConfigException) {
                fail("On-device settings are invalid: ${e.message}")
            }
        }
    }

    /** Updates only `devPager.repos` in the on-device overrides, keeping every other override. */
    private suspend fun setRepos(repos: List<RepoRef>) {
        val current = SettingsMerger.parse(overrides.overrides.first())
        val pager = (current.devPager ?: DevPagerLayer()).copy(repos = repos.map { it.toString() })
        overrides.save(SettingsMerger.encode(current.copy(devPager = pager)))
    }

    private suspend fun reload(message: String?) {
        val repos = settings.settings.first().devPager.repos
        val hasToken =
            try {
                tokens.get() != null
            } catch (e: IOException) {
                false
            } catch (e: ProviderException) {
                false
            }
        mutableState.value = State(repos = repos, hasToken = hasToken, busy = false, message = message)
    }

    private fun fail(message: String) {
        mutableState.value = mutableState.value.copy(busy = false, message = message, error = true)
    }

    companion object {
        /** One repository per line or comma; blank entries are skipped and duplicates (in any case) dropped. */
        fun parseRepos(text: String): List<RepoRef> = text
            .split('\n', ',')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map(RepoRef::parse)
            .distinctBy { it.toString().lowercase() }
    }
}
