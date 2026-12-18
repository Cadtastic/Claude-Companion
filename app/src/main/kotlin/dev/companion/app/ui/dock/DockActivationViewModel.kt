package dev.companion.app.ui.dock

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.dock.DockActivation
import dev.companion.domain.dock.DockTransition
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Charger connect and disconnect as dock transitions (F6); navigation decides
 * whether to follow them. Lives as long as the activity's ViewModel store, so a
 * recreated activity does not re-enter the dock while still charging.
 */
@HiltViewModel
class DockActivationViewModel
@Inject
constructor(power: PowerMonitor, settings: SettingsRepository) : ViewModel() {
    private val activation = DockActivation()
    val transitions: Flow<DockTransition> = activation.transitions(power.status, settings.settings.map { it.dock })
}
