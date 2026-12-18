package dev.companion.app.ui.dock

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.dock.DockTransition
import dev.companion.domain.dock.dockTransitions
import dev.companion.domain.port.PowerMonitor
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/** Charger connect and disconnect as dock transitions (F6); navigation decides whether to follow them. */
@HiltViewModel
class DockActivationViewModel
@Inject
constructor(power: PowerMonitor, settings: SettingsRepository) : ViewModel() {
    val transitions: Flow<DockTransition> = dockTransitions(power.status, settings.settings.map { it.dock })
}
