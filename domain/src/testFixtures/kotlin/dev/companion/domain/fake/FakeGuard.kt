package dev.companion.domain.fake

import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.model.GuardState
import dev.companion.domain.port.BluetoothPresence
import dev.companion.domain.port.GuardStore
import dev.companion.domain.port.GuardedFeature
import dev.companion.domain.port.WifiPresence
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow

class InMemoryGuardStore(initial: GuardState = GuardState()) : GuardStore {
    override val state: MutableStateFlow<GuardState> = MutableStateFlow(initial)
    var clears: Int = 0
        private set

    override suspend fun update(change: (GuardState) -> GuardState): GuardState {
        val next = change(state.value)
        state.value = next
        return next
    }

    override suspend fun clearAll() {
        clears++
        state.value = GuardState()
    }
}

class FakeWifiPresence(ssid: String? = null) : WifiPresence {
    override val connectedSsid: MutableStateFlow<String?> = MutableStateFlow(ssid)
}

class FakeBluetoothPresence(devices: Set<BluetoothDeviceRef> = emptySet()) : BluetoothPresence {
    override val connectedDevices: MutableStateFlow<Set<BluetoothDeviceRef>> = MutableStateFlow(devices)
}

/**
 * A guarded feature that records how often it started and whether it is
 * running. [failWith] makes the next run throw; [returnAtOnce] makes it end
 * without being cancelled.
 */
class FakeGuardedFeature(override val id: String) : GuardedFeature {
    val running = MutableStateFlow(false)
    var starts: Int = 0
        private set
    var failWith: Exception? = null
    var returnAtOnce: Boolean = false

    override suspend fun run() {
        starts++
        failWith?.let {
            failWith = null
            throw it
        }
        if (returnAtOnce) return
        running.value = true
        try {
            awaitCancellation()
        } finally {
            running.value = false
        }
    }
}
