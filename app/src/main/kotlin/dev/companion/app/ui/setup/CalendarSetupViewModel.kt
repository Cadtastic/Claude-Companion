package dev.companion.app.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.data.calendar.CalendarHttp
import dev.companion.data.config.ConfigException
import dev.companion.data.config.DockCalendarLayer
import dev.companion.data.config.DockLayer
import dev.companion.data.config.SettingsMerger
import dev.companion.data.config.SettingsOverrideStore
import dev.companion.domain.model.CalendarAccount
import dev.companion.domain.model.CalendarSourceType
import dev.companion.domain.port.CalendarAccountStore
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
 * Sets up the dock's calendar (F6): the source type goes into the on-device
 * settings overrides, the URL and credentials into the encrypted account store.
 * Neither ever reaches the repo (docs/dock.md).
 */
@HiltViewModel
class CalendarSetupViewModel
@Inject
constructor(
    private val accounts: CalendarAccountStore,
    private val overrides: SettingsOverrideStore,
    private val settings: SettingsRepository,
) : ViewModel() {
    data class State(
        val source: CalendarSourceType = CalendarSourceType.NONE,
        val hasAccount: Boolean = false,
        val busy: Boolean = true,
        val message: String? = null,
        val error: Boolean = false,
    )

    private val mutableState = MutableStateFlow(State())
    val state: StateFlow<State> = mutableState.asStateFlow()

    init {
        viewModelScope.launch { reload(message = null) }
    }

    fun save(source: CalendarSourceType, url: String, username: String, password: String) {
        if (source != CalendarSourceType.NONE && CalendarHttp.secureUrl(url) == null) {
            mutableState.value = mutableState.value.copy(message = "Use an https:// or webcal:// URL.", error = true)
            return
        }
        run("Saved. The dock reads it next time it opens.") {
            if (source != CalendarSourceType.NONE) {
                accounts.set(
                    CalendarAccount(
                        url = url.trim(),
                        username = username.trim().ifEmpty { null },
                        password = password.ifEmpty { null },
                    ),
                )
            }
            setSource(source)
        }
    }

    fun clear() {
        run("Calendar removed from this device.") {
            accounts.clear()
            setSource(CalendarSourceType.NONE)
        }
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
                fail("Could not store the account securely: ${e.javaClass.simpleName}")
            } catch (e: ProviderException) {
                fail("Could not store the account securely: ${e.javaClass.simpleName}")
            } catch (e: IOException) {
                fail("Could not save: ${e.javaClass.simpleName}")
            } catch (e: ConfigException) {
                fail("On-device settings are invalid: ${e.message}")
            }
        }
    }

    /** Updates only `dock.calendar.source` in the on-device overrides, keeping every other override. */
    private suspend fun setSource(source: CalendarSourceType) {
        val current = SettingsMerger.parse(overrides.overrides.first())
        val dock = current.dock ?: DockLayer()
        val calendar = (dock.calendar ?: DockCalendarLayer()).copy(source = source.name.lowercase())
        overrides.save(SettingsMerger.encode(current.copy(dock = dock.copy(calendar = calendar))))
    }

    private suspend fun reload(message: String?) {
        val source = settings.settings.first().dock.calendar.source
        val hasAccount =
            try {
                accounts.get() != null
            } catch (e: IOException) {
                false
            } catch (e: ProviderException) {
                false
            }
        mutableState.value = State(source = source, hasAccount = hasAccount, busy = false, message = message)
    }

    private fun fail(message: String) {
        mutableState.value = mutableState.value.copy(busy = false, message = message, error = true)
    }
}
