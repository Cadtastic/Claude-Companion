package dev.companion.domain.dock

import dev.companion.domain.model.DockSettings
import dev.companion.domain.model.PowerStatus
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DockActivationTest {
    private fun power(vararg charging: Boolean) = charging.mapIndexed { i, c -> PowerStatus(c, 50 + i) }.toTypedArray()

    @Test
    fun `enters on connect and leaves on disconnect, ignoring battery changes`() = runTest {
        val statuses = flowOf(*power(false, false, true, true, false))
        val transitions = dockTransitions(statuses, flowOf(DockSettings())).toList()
        assertEquals(listOf(DockTransition.ENTER, DockTransition.EXIT), transitions)
    }

    @Test
    fun `enters when starting on the charger but never exits from an unknown start`() = runTest {
        assertEquals(
            listOf(DockTransition.ENTER),
            dockTransitions(flowOf(*power(true)), flowOf(DockSettings())).toList(),
        )
        assertEquals(emptyList(), dockTransitions(flowOf(*power(false)), flowOf(DockSettings())).toList())
    }

    @Test
    fun `respects the activation switches`() = runTest {
        val off = DockSettings(activateOnCharge = false, exitOnUnplug = false)
        assertEquals(emptyList(), dockTransitions(flowOf(*power(false, true, false)), flowOf(off)).toList())
    }
}
