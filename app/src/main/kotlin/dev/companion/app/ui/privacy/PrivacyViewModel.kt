package dev.companion.app.ui.privacy

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.model.GuardModelState
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.model.PrivacyGuardSettings
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.SensitivePlaceMarks
import dev.companion.domain.port.SensitiveRegionDetector
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** One saved place and whether the guard treats it as sensitive. */
data class PlaceMark(val id: String, val name: String, val sensitive: Boolean)

/**
 * Backs the privacy guard screen (F16): model status, a manual model
 * download, and which saved places are sensitive. Policy is config
 * (docs/configuration.md#privacy-guard); places are marked here only.
 */
@HiltViewModel
class PrivacyViewModel
@Inject
constructor(
    settings: SettingsRepository,
    places: LocationReminderStore,
    private val marks: SensitivePlaceMarks,
    private val detector: SensitiveRegionDetector,
    private val location: LocationSource,
) : ViewModel() {
    val guard: StateFlow<PrivacyGuardSettings?> =
        settings.settings
            .map<_, PrivacyGuardSettings?> { it.privacy }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val models: StateFlow<GuardModelState> = detector.state

    /** Saved places by name; "here" places made for a single reminder are left out. */
    val places: StateFlow<List<PlaceMark>> =
        combine(places.book, marks.marked) { book, marked ->
            book.places
                .filterNot { it.transient }
                .sortedBy { it.name.lowercase() }
                .map { PlaceMark(it.id, it.name, it.id in marked) }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

    private val mutableLocationStatus = MutableStateFlow(location.status())
    val locationStatus: StateFlow<LocationStatus> = mutableLocationStatus.asStateFlow()

    fun refreshLocationStatus() {
        mutableLocationStatus.value = location.status()
    }

    fun setSensitive(placeId: String, sensitive: Boolean) {
        viewModelScope.launch { guarded("save a sensitive place") { marks.mark(placeId, sensitive) } }
    }

    /** Fetches the models now, for example on Wi-Fi before going out. */
    fun downloadModels() {
        viewModelScope.launch { guarded("prepare privacy models") { detector.prepare() } }
    }

    private suspend fun guarded(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // UI boundary: a storage failure is logged by type only (never place names) and must not crash HOME.
            Log.w(TAG, "Could not $what: ${e.javaClass.simpleName}")
        }
    }

    private companion object {
        const val TAG = "PrivacyGuard"
        const val STOP_TIMEOUT_MS = 5_000L
    }
}
