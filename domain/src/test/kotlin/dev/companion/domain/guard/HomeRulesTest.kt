package dev.companion.domain.guard

import dev.companion.domain.fake.northOf
import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.HomePresence
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeRulesTest {
    private val center = GeoPoint(45.0, -93.0)
    private val home = GuardHome(place = center, radiusMeters = 150)
    private val settings = GuardSettings()

    private fun presence(meters: Double, accuracy: Float = 10f, before: HomePresence = HomePresence.UNKNOWN) =
        HomeRules.placePresence(home, northOf(center, meters, accuracy), before, settings)

    @Test
    fun `inside the circle is home`() {
        assertEquals(HomePresence.HOME, presence(100.0))
    }

    @Test
    fun `beyond radius plus hysteresis and error is away`() {
        assertEquals(HomePresence.AWAY, presence(300.0))
    }

    @Test
    fun `near the edge keeps what was known`() {
        assertEquals(HomePresence.HOME, presence(180.0, before = HomePresence.HOME))
        assertEquals(HomePresence.AWAY, presence(180.0, before = HomePresence.AWAY))
        assertEquals(HomePresence.UNKNOWN, presence(180.0))
    }

    @Test
    fun `a fix too inaccurate to trust changes nothing`() {
        assertEquals(HomePresence.HOME, presence(5_000.0, accuracy = 500f, before = HomePresence.HOME))
    }

    @Test
    fun `an error circle reaching back over the edge is not away`() {
        // 260 m out with 80 m error could still be 180 m out: within radius + hysteresis.
        assertEquals(HomePresence.UNKNOWN, presence(260.0, accuracy = 80f))
    }

    @Test
    fun `no place keeps what was known`() {
        val noPlace = GuardHome(wifiSsids = setOf("home"))
        assertEquals(
            HomePresence.AWAY,
            HomeRules.placePresence(noPlace, northOf(center, 0.0), HomePresence.AWAY, settings),
        )
    }

    @Test
    fun `home wifi or a home bluetooth device says home`() {
        val radioHome =
            GuardHome(
                wifiSsids = setOf("HomeNet"),
                bluetoothDevices = setOf(BluetoothDeviceRef("aa:bb:cc:dd:ee:ff", "Car")),
            )
        assertTrue(HomeRules.radioSaysHome(radioHome, "HomeNet", emptySet()))
        assertTrue(HomeRules.radioSaysHome(radioHome, null, setOf(BluetoothDeviceRef("AA:BB:CC:DD:EE:FF", "Car"))))
        assertFalse(HomeRules.radioSaysHome(radioHome, "homenet", emptySet()))
        assertFalse(HomeRules.radioSaysHome(radioHome, null, setOf(BluetoothDeviceRef("11:22:33:44:55:66", "Other"))))
    }
}
