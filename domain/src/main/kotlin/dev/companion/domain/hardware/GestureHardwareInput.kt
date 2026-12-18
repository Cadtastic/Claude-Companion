package dev.companion.domain.hardware

import dev.companion.domain.model.ButtonInput
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.KeyMap
import dev.companion.domain.port.HardwareInput
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn

/**
 * [HardwareInput] built from any number of raw button sources (device keys, the
 * on-screen simulator, tests). Gesture timing follows the latest [KeyMap], so a
 * changed setting applies without a restart and without dropping a press that
 * is in progress.
 */
public class GestureHardwareInput(
    sources: List<Flow<ButtonInput>>,
    keyMap: Flow<KeyMap>,
    scope: CoroutineScope,
    initialKeyMap: KeyMap = KeyMap(emptyMap()),
) : HardwareInput {
    private val currentKeyMap: StateFlow<KeyMap> = keyMap.stateIn(scope, SharingStarted.Eagerly, initialKeyMap)

    override val events: SharedFlow<HardwareEvent> =
        sources
            .merge()
            .toHardwareEvents { currentKeyMap.value }
            .shareIn(scope, SharingStarted.Eagerly)
}
