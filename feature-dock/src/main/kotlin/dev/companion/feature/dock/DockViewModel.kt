package dev.companion.feature.dock

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.dock.DockCommand
import dev.companion.domain.dock.DockDashboard
import dev.companion.domain.dock.DockState
import dev.companion.domain.port.HardwareInput
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

/**
 * Thin adapter between [DockDashboard] (all dock logic, unit tested in
 * `:domain`) and the Compose screen.
 */
@HiltViewModel
class DockViewModel
@Inject
constructor(private val dashboard: DockDashboard, private val hardware: HardwareInput) :
    ViewModel() {
    val state: StateFlow<DockState> = dashboard.state
    val commands: SharedFlow<DockCommand> = dashboard.commands

    /**
     * Runs the dashboard until the caller's scope ends. The screen calls it from
     * a composition effect, so the calendar, the brief and hardware input are
     * only active while the dock is on screen.
     */
    suspend fun bind() {
        dashboard.run(hardware.events)
    }

    fun wake() = dashboard.wake()

    fun refreshBrief() = dashboard.refreshBrief()
}
