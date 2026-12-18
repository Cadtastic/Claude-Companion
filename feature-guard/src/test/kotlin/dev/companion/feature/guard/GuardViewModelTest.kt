package dev.companion.feature.guard

import dev.companion.domain.fake.FakeBluetoothPresence
import dev.companion.domain.fake.FakeHardwareInput
import dev.companion.domain.fake.FakeLocationSource
import dev.companion.domain.fake.FakeWifiPresence
import dev.companion.domain.fake.InMemoryGuardStore
import dev.companion.domain.fake.fixAt
import dev.companion.domain.guard.GuardPolicy
import dev.companion.domain.guard.HomeDetector
import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardState
import dev.companion.domain.model.PowerTier
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

@OptIn(ExperimentalCoroutinesApi::class)
class GuardViewModelTest {
    private val store = InMemoryGuardStore()
    private val wifi = FakeWifiPresence()
    private val bluetooth = FakeBluetoothPresence()
    private val location = FakeLocationSource()
    private val settings = MutableStateFlow(GuardSettings())
    private lateinit var viewModel: GuardViewModel

    @BeforeEach
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val detector = HomeDetector(store, wifi, bluetooth, location, settings)
        val policy = GuardPolicy(store, detector, MutableStateFlow(PowerTier.NORMAL), settings)
        viewModel = GuardViewModel(FakeHardwareInput(), store, policy, wifi, bluetooth, location, settings, emptyList())
    }

    @AfterEach
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `the switch is saved`() {
        viewModel.setMode(GuardMode.AUTO)
        assertEquals(GuardMode.AUTO, store.state.value.mode)
    }

    @Test
    fun `mark here as home saves an accurate fix with the configured radius`() {
        location.current = fixAt(45.0, -93.0, accuracy = 20f)
        viewModel.markHereAsHome()
        assertEquals(GeoPoint(45.0, -93.0), store.state.value.home.place)
        assertEquals(GuardSettings().homeRadiusMeters, store.state.value.home.radiusMeters)
        assertEquals(GuardNotice.HOME_PLACE_SAVED, viewModel.notice.value)
    }

    @Test
    fun `a rough or missing fix is not saved`() {
        location.current = fixAt(45.0, -93.0, accuracy = 400f)
        viewModel.markHereAsHome()
        assertEquals(GuardNotice.FIX_TOO_POOR, viewModel.notice.value)
        location.current = null
        viewModel.markHereAsHome()
        assertEquals(GuardNotice.NO_FIX, viewModel.notice.value)
        assertNull(store.state.value.home.place)
    }

    @Test
    fun `current wifi and bluetooth devices can be added and removed`() {
        val collect = backgroundCollect()
        wifi.connectedSsid.value = "HomeNet"
        viewModel.addCurrentWifi()
        assertEquals(setOf("HomeNet"), store.state.value.home.wifiSsids)
        viewModel.removeWifi("HomeNet")
        assertEquals(emptySet(), store.state.value.home.wifiSsids)

        val speaker = BluetoothDeviceRef("AA:BB:CC:DD:EE:FF", "Speaker")
        viewModel.addBluetooth(speaker)
        assertEquals(setOf(speaker), store.state.value.home.bluetoothDevices)
        viewModel.removeBluetooth(speaker)
        assertEquals(emptySet(), store.state.value.home.bluetoothDevices)
        collect.cancel()
    }

    @Test
    fun `adding wifi while not connected says so`() {
        viewModel.addCurrentWifi()
        assertEquals(GuardNotice.NOT_ON_WIFI, viewModel.notice.value)
    }

    @Test
    fun `clear all turns the guard off and forgets home`() {
        store.state.value = GuardState(GuardMode.ON)
        viewModel.clearAll()
        assertEquals(1, store.clears)
        assertEquals(GuardState(), store.state.value)
        assertEquals(GuardNotice.CLEARED, viewModel.notice.value)
    }

    /** currentSsid is WhileSubscribed: keep it hot, as the screen would. */
    private fun backgroundCollect(): Job = CoroutineScope(Dispatchers.Main).launch { viewModel.currentSsid.collect {} }
}
