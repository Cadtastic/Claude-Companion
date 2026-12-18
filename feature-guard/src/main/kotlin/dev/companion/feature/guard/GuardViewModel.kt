package dev.companion.feature.guard

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.companion.domain.guard.GuardPolicy
import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardState
import dev.companion.domain.model.GuardStatus
import dev.companion.domain.model.HardwareEvent
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.port.BluetoothPresence
import dev.companion.domain.port.GuardStore
import dev.companion.domain.port.HardwareInput
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.WifiPresence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** A one-line result of the last action, shown until the next one. */
enum class GuardNotice {
    HOME_PLACE_SAVED,
    NO_FIX,
    FIX_TOO_POOR,
    NOT_ON_WIFI,
    WIFI_ADDED,
    BLUETOOTH_ADDED,
    CLEARED,
}

/**
 * The security guard screen (F12, ADR-0020): the master switch (off, on, or
 * auto at home), what it is doing now and why, and the home rules for auto
 * mode. Home is marked from a local fix, the connected Wi-Fi, or a connected
 * Bluetooth device; nothing here leaves the device.
 *
 * The wheel scrolls. Plain constructor injection: the app's composition
 * root builds this, so the feature module has no DI framework dependency.
 */
class GuardViewModel(
    hardware: HardwareInput,
    private val store: GuardStore,
    policy: GuardPolicy,
    wifi: WifiPresence,
    bluetooth: BluetoothPresence,
    private val location: LocationSource,
    private val settings: Flow<GuardSettings>,
    /** Ids of the guarded features built into this launcher, shown so the user knows what the switch covers. */
    val featureIds: List<String>,
) : ViewModel() {
    val state: StateFlow<GuardState> =
        store.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), GuardState())

    /** Null until the first status arrives. */
    val status: StateFlow<GuardStatus?> =
        policy.status.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val currentSsid: StateFlow<String?> =
        wifi.connectedSsid.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    val connectedDevices: StateFlow<Set<BluetoothDeviceRef>> =
        bluetooth.connectedDevices.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptySet())

    private val mutableLocationStatus = MutableStateFlow(location.status())

    /** Refreshed each time the screen appears and after a permission answer. */
    val locationStatus: StateFlow<LocationStatus> = mutableLocationStatus.asStateFlow()

    private val mutableNotice = MutableStateFlow<GuardNotice?>(null)
    val notice: StateFlow<GuardNotice?> = mutableNotice.asStateFlow()

    private val mutableBusy = MutableStateFlow(false)

    /** True while waiting for a fix to mark home. */
    val busy: StateFlow<Boolean> = mutableBusy.asStateFlow()

    private val mutableScroll = MutableSharedFlow<Int>(extraBufferCapacity = SCROLL_BUFFER)

    /** +1 to scroll down one step, -1 to scroll up. */
    val scrollRequests: SharedFlow<Int> = mutableScroll.asSharedFlow()

    private var visible = false

    init {
        viewModelScope.launch {
            hardware.events.collect { event ->
                if (!visible) return@collect
                when (event) {
                    HardwareEvent.WheelUp -> mutableScroll.tryEmit(-1)
                    HardwareEvent.WheelDown -> mutableScroll.tryEmit(+1)
                    else -> Unit
                }
            }
        }
    }

    fun setVisible(isVisible: Boolean) {
        visible = isVisible
        if (isVisible) refreshLocationStatus()
    }

    fun refreshLocationStatus() {
        mutableLocationStatus.value = location.status()
    }

    fun setMode(mode: GuardMode) {
        viewModelScope.launch { store.update { it.copy(mode = mode) } }
    }

    /** Saves the current position as home, with the radius from `guard.json`. */
    fun markHereAsHome() {
        if (mutableBusy.value) return
        mutableBusy.value = true
        viewModelScope.launch {
            try {
                val config = settings.first()
                val fix = location.currentFix(FIX_TIMEOUT_MS)
                mutableNotice.value =
                    when {
                        fix == null -> GuardNotice.NO_FIX
                        fix.accuracyMeters > config.homeRadiusMeters -> GuardNotice.FIX_TOO_POOR
                        else -> {
                            store.update {
                                it.copy(home = it.home.copy(place = fix.point, radiusMeters = config.homeRadiusMeters))
                            }
                            GuardNotice.HOME_PLACE_SAVED
                        }
                    }
            } finally {
                mutableBusy.value = false
            }
        }
    }

    fun forgetHomePlace() = updateHome { it.copy(place = null) }

    fun addCurrentWifi() {
        val ssid = currentSsid.value
        if (ssid == null) {
            mutableNotice.value = GuardNotice.NOT_ON_WIFI
            return
        }
        updateHome { it.copy(wifiSsids = it.wifiSsids + ssid) }
        mutableNotice.value = GuardNotice.WIFI_ADDED
    }

    fun removeWifi(ssid: String) = updateHome { it.copy(wifiSsids = it.wifiSsids - ssid) }

    fun addBluetooth(device: BluetoothDeviceRef) {
        updateHome { home ->
            home.copy(
                bluetoothDevices =
                home.bluetoothDevices.filterNot { it.address == device.address }.toSet() + device,
            )
        }
        mutableNotice.value = GuardNotice.BLUETOOTH_ADDED
    }

    fun removeBluetooth(device: BluetoothDeviceRef) = updateHome { home ->
        home.copy(bluetoothDevices = home.bluetoothDevices.filterNot { it.address == device.address }.toSet())
    }

    /** Turns the guard off and forgets every home rule. */
    fun clearAll() {
        viewModelScope.launch {
            store.clearAll()
            mutableNotice.value = GuardNotice.CLEARED
        }
    }

    private fun updateHome(change: (GuardHome) -> GuardHome) {
        viewModelScope.launch { store.update { it.copy(home = change(it.home)) } }
    }

    private companion object {
        const val SCROLL_BUFFER = 8
        const val STOP_TIMEOUT_MS = 5_000L
        const val FIX_TIMEOUT_MS = 60_000L
    }
}
