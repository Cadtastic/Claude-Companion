package dev.companion.domain.hardware

import app.cash.turbine.test
import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.ButtonInput.Action.DOWN
import dev.companion.domain.model.ButtonInput.Action.UP
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.KeyMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class GestureDetectorTest {
    private val keyMap =
        KeyMap(
            bindings = Button.entries.associateWith { null },
            doublePressWindowMs = 300,
            longPressMs = 500,
        )

    private fun press(button: Button, action: ButtonInput.Action, at: Long) = ButtonInput(button, action, at)

    @Test
    fun `short ptt press emits down then up`() = runTest {
        val input = Channel<ButtonInput>(Channel.UNLIMITED)
        input.receiveAsFlow().toHardwareEvents(keyMap).test {
            input.send(press(Button.PTT, DOWN, 0))
            assertEquals(HardwareEvent.PttDown, awaitItem())
            input.send(press(Button.PTT, UP, 100))
            assertEquals(HardwareEvent.PttUp, awaitItem())
            advanceTimeBy(1_000)
            expectNoEvents()
        }
    }

    @Test
    fun `holding ptt emits long press while still down`() = runTest {
        val input = Channel<ButtonInput>(Channel.UNLIMITED)
        input.receiveAsFlow().toHardwareEvents(keyMap).test {
            input.send(press(Button.PTT, DOWN, 0))
            assertEquals(HardwareEvent.PttDown, awaitItem())
            advanceTimeBy(499)
            runCurrent()
            expectNoEvents()
            advanceTimeBy(2)
            assertEquals(HardwareEvent.PttLongPress, awaitItem())
            input.send(press(Button.PTT, UP, 900))
            assertEquals(HardwareEvent.PttUp, awaitItem())
        }
    }

    @Test
    fun `second press inside the window emits double after its down`() = runTest {
        val input = Channel<ButtonInput>(Channel.UNLIMITED)
        input.receiveAsFlow().toHardwareEvents(keyMap).test {
            input.send(press(Button.PTT, DOWN, 0))
            input.send(press(Button.PTT, UP, 80))
            input.send(press(Button.PTT, DOWN, 300))
            assertEquals(
                listOf(HardwareEvent.PttDown, HardwareEvent.PttUp, HardwareEvent.PttDown, HardwareEvent.DoublePtt),
                List(4) { awaitItem() },
            )
            input.send(press(Button.PTT, UP, 350))
            assertEquals(HardwareEvent.PttUp, awaitItem())
            // A third quick press is a fresh sequence, not another double.
            input.send(press(Button.PTT, DOWN, 400))
            assertEquals(HardwareEvent.PttDown, awaitItem())
            input.send(press(Button.PTT, UP, 450))
            assertEquals(HardwareEvent.PttUp, awaitItem())
        }
    }

    @Test
    fun `second press outside the window is not a double`() = runTest {
        val input = Channel<ButtonInput>(Channel.UNLIMITED)
        input.receiveAsFlow().toHardwareEvents(keyMap).test {
            input.send(press(Button.PTT, DOWN, 0))
            input.send(press(Button.PTT, UP, 80))
            input.send(press(Button.PTT, DOWN, 381))
            input.send(press(Button.PTT, UP, 400))
            assertEquals(
                listOf(HardwareEvent.PttDown, HardwareEvent.PttUp, HardwareEvent.PttDown, HardwareEvent.PttUp),
                List(4) { awaitItem() },
            )
        }
    }

    @Test
    fun `key repeat and stray releases are ignored`() = runTest {
        val input = Channel<ButtonInput>(Channel.UNLIMITED)
        input.receiveAsFlow().toHardwareEvents(keyMap).test {
            input.send(press(Button.PTT, UP, 0))
            input.send(press(Button.PTT, DOWN, 10))
            input.send(press(Button.PTT, DOWN, 40))
            input.send(press(Button.PTT, DOWN, 70))
            input.send(press(Button.PTT, UP, 100))
            assertEquals(listOf(HardwareEvent.PttDown, HardwareEvent.PttUp), List(2) { awaitItem() })
            expectNoEvents()
        }
    }

    @Test
    fun `wheel emits one event per detent`() = runTest {
        val input = Channel<ButtonInput>(Channel.UNLIMITED)
        input.receiveAsFlow().toHardwareEvents(keyMap).test {
            input.send(press(Button.WHEEL_UP, DOWN, 0))
            input.send(press(Button.WHEEL_UP, DOWN, 5))
            input.send(press(Button.WHEEL_UP, UP, 10))
            input.send(press(Button.WHEEL_DOWN, DOWN, 20))
            input.send(press(Button.WHEEL_DOWN, UP, 30))
            input.send(press(Button.WHEEL_PRESS, DOWN, 40))
            input.send(press(Button.WHEEL_PRESS, UP, 50))
            assertEquals(
                listOf(HardwareEvent.WheelUp, HardwareEvent.WheelDown, HardwareEvent.WheelPress),
                List(3) { awaitItem() },
            )
            expectNoEvents()
        }
    }
}
