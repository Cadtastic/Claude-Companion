package dev.companion.domain.dock

import dev.companion.domain.model.DockSettings
import dev.companion.domain.model.PowerStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow

/**
 * Turns charger changes into dock transitions (F6): connecting a charger, or
 * starting while already on one, asks to enter the dock when
 * [DockSettings.activateOnCharge] is on; disconnecting asks to leave it when
 * [DockSettings.exitOnUnplug] is on. Battery level changes are ignored.
 *
 * The UI decides whether to follow a transition, for example only from the
 * walkie-talkie screen, so plugging in never interrupts Look or an answer.
 */
public fun dockTransitions(power: Flow<PowerStatus>, settings: Flow<DockSettings>): Flow<DockTransition> = flow {
    var previous: Boolean? = null
    power.collect { status ->
        val charging = status.charging
        if (charging == previous) return@collect
        val wasCharging = previous
        previous = charging
        val current = settings.first()
        when {
            charging && current.activateOnCharge -> emit(DockTransition.ENTER)
            !charging && wasCharging == true && current.exitOnUnplug -> emit(DockTransition.EXIT)
        }
    }
}
