package dev.companion.domain.hardware

import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.KeyMap
import dev.companion.domain.port.HardwareInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn

/**
 * [HardwareInput] built from any number of raw button sources (device keys, the
 * on-screen simulator, tests). Gesture timing follows the current [KeyMap], so a
 * changed setting applies without a restart.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class GestureHardwareInput(sources: List<Flow<ButtonInput>>, keyMap: Flow<KeyMap>, scope: CoroutineScope) :
    HardwareInput {
    private val buttons: Flow<ButtonInput> = sources.merge()

    override val events: SharedFlow<HardwareEvent> =
        keyMap
            .distinctUntilChanged()
            .flatMapLatest { map -> buttons.toHardwareEvents(map) }
            .shareIn(scope, SharingStarted.Eagerly)
}
