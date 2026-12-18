package dev.companion.domain.hardware

import app.cash.turbine.test
import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.HardwareEvent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class GestureHardwareInputTest {
    @Test
    fun `merges sources and applies gestures`() = runTest(UnconfinedTestDispatcher()) {
        var now = 0L
        val first = SimulatedButtonSource { now }
        val second = SimulatedButtonSource { now }
        val input =
            GestureHardwareInput(
                sources = listOf(first.buttons, second.buttons),
                keyMap = MutableStateFlow(testSettings().keyMap),
                scope = backgroundScope,
            )

        input.events.test {
            first.press(Button.PTT, ButtonInput.Action.DOWN)
            assertEquals(HardwareEvent.PttDown, awaitItem())
            now = 50
            second.press(Button.PTT, ButtonInput.Action.UP)
            assertEquals(HardwareEvent.PttUp, awaitItem())
            second.click(Button.WHEEL_DOWN)
            assertEquals(HardwareEvent.WheelDown, awaitItem())
        }
    }
}
