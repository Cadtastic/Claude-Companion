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
 * It remembers the last charging state across collections, so re-collecting
 * (for example after the activity is recreated) does not ask to enter again
 * while the device simply stays on the charger. Keep one instance for the
 * life of the screen, such as in a ViewModel.
 *
 * The UI decides whether to follow a transition, for example only from the
 * walkie-talkie screen, so plugging in never interrupts Look or an answer.
 */
public class DockActivation {
    @Volatile private var lastCharging: Boolean? = null

    public fun transitions(power: Flow<PowerStatus>, settings: Flow<DockSettings>): Flow<DockTransition> = flow {
        power.collect { status ->
            val charging = status.charging
            val previous = lastCharging
            if (charging == previous) return@collect
            lastCharging = charging
            val current = settings.first()
            when {
                charging && current.activateOnCharge -> emit(DockTransition.ENTER)
                !charging && previous == true && current.exitOnUnplug -> emit(DockTransition.EXIT)
            }
        }
    }
}
