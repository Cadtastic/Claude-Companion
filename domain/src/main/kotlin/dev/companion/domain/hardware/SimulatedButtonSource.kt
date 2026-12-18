package dev.companion.domain.hardware

import dev.companion.domain.model.Button
import dev.companion.domain.model.ButtonInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * A button source driven by software: the debug screen's on-screen PTT and wheel
 * controls, an emulator without the R1's hardware, or tests.
 */
public class SimulatedButtonSource(private val clock: () -> Long) {
    private val flow = MutableSharedFlow<ButtonInput>(extraBufferCapacity = 64)

    public val buttons: Flow<ButtonInput> = flow

    public fun press(button: Button, action: ButtonInput.Action) {
        flow.tryEmit(ButtonInput(button, action, clock()))
    }

    /** A full press and release, for wheel detents. */
    public fun click(button: Button) {
        press(button, ButtonInput.Action.DOWN)
        press(button, ButtonInput.Action.UP)
    }
}
