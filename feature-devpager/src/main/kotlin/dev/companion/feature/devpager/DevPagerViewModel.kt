package dev.companion.feature.devpager

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.devpager.DevPager
import dev.companion.domain.devpager.DevPagerCommand
import dev.companion.domain.devpager.DevPagerState
import dev.companion.domain.hardware.SimulatedButtonSource
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.port.HardwareInput
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Thin adapter between [DevPager] (all pager logic, unit tested in
 * `:domain`) and the Compose screen.
 */
@HiltViewModel
class DevPagerViewModel
@Inject
constructor(
    private val pager: DevPager,
    private val hardware: HardwareInput,
    private val simulator: SimulatedButtonSource,
) : ViewModel() {
    val state: StateFlow<DevPagerState> = pager.state
    val commands: SharedFlow<DevPagerCommand> = pager.commands
    val scrollRequests: SharedFlow<Int> = pager.scrollRequests

    /**
     * Runs the pager until the caller's scope ends. The screen calls it from a
     * lifecycle effect, so refreshes and hardware input are only active while
     * the pager is on screen.
     */
    suspend fun bind() {
        pager.run(hardware.events)
    }

    fun refresh() = pager.refresh()

    fun moveFocus(step: Int) = pager.moveFocus(step)

    fun dismissAnswer() = pager.dismissAnswer()

    fun openFocused() {
        viewModelScope.launch { pager.openFocused() }
    }

    /** The on-screen hold-to-ask pad behaves like the PTT button. */
    fun pressPtt() = simulator.press(Button.PTT, ButtonInput.Action.DOWN)

    fun releasePtt() = simulator.press(Button.PTT, ButtonInput.Action.UP)
}
