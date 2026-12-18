package dev.companion.domain.dock

import dev.companion.domain.model.DockSettings
import dev.companion.domain.model.PowerStatus
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class DockActivationTest {
    private fun power(vararg charging: Boolean) =
        flowOf(*charging.mapIndexed { i, c -> PowerStatus(c, 50 + i) }.toTypedArray())

    private suspend fun DockActivation.run(vararg charging: Boolean, settings: DockSettings = DockSettings()) =
        transitions(power(*charging), flowOf(settings)).toList()

    @Test
    fun `enters on connect and leaves on disconnect, ignoring battery changes`() = runTest {
        assertEquals(
            listOf(DockTransition.ENTER, DockTransition.EXIT),
            DockActivation().run(false, false, true, true, false),
        )
    }

    @Test
    fun `enters when starting on the charger but never exits from an unknown start`() = runTest {
        assertEquals(listOf(DockTransition.ENTER), DockActivation().run(true))
        assertEquals(emptyList(), DockActivation().run(false))
    }

    @Test
    fun `collecting again while still charging does not enter again`() = runTest {
        val activation = DockActivation()
        assertEquals(listOf(DockTransition.ENTER), activation.run(true))
        assertEquals(emptyList(), activation.run(true))
        assertEquals(listOf(DockTransition.EXIT), activation.run(false))
    }

    @Test
    fun `respects the activation switches`() = runTest {
        val off = DockSettings(activateOnCharge = false, exitOnUnplug = false)
        assertEquals(emptyList(), DockActivation().run(false, true, false, settings = off))
    }
}
