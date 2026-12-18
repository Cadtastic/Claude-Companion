package dev.companion.feature.duet

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.companion.domain.duet.DuetPager
import dev.companion.domain.duet.DuetPagerState
import dev.companion.domain.port.HardwareInput
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Thin adapter between [DuetPager] (all pager logic, unit tested in `:domain`)
 * and the Compose screen.
 */
@HiltViewModel
class DuetPagerViewModel
@Inject
constructor(private val pager: DuetPager, private val hardware: HardwareInput) :
    ViewModel() {
    val state: StateFlow<DuetPagerState> = pager.state

    /**
     * Drives the pager from hardware input until the caller's scope ends. The
     * screen calls it from a composition effect, so PTT and the wheel only act
     * on the pager while it is on screen.
     */
    suspend fun bindInput() {
        pager.run(hardware.events)
    }

    fun onResume() = pager.refresh()

    fun clearNotice() = pager.clearNotice()

    /** Touch on a card body: focus it without triggering anything. */
    fun focus(key: String) = pager.select(key)

    /** Touch on a choice: focus it and trigger it, like PTT would. */
    fun tap(key: String, choice: Int) {
        pager.select(key, choice)
        viewModelScope.launch { pager.activate() }
    }

    fun openDuet() {
        viewModelScope.launch { pager.openDuet() }
    }

    fun activate() {
        viewModelScope.launch { pager.activate() }
    }
}
