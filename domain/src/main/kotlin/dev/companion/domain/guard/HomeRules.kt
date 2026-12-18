package dev.companion.domain.guard

import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.HomePresence
import dev.companion.domain.model.LocationFix
import dev.companion.domain.reminders.Geo

/** Pure home rules for the guard's auto mode (ADR-0020). */
public object HomeRules {
    /** True when the connected Wi-Fi or any connected Bluetooth device is one of [home]'s. */
    public fun radioSaysHome(home: GuardHome, ssid: String?, devices: Set<BluetoothDeviceRef>): Boolean {
        val wifi = ssid != null && ssid in home.wifiSsids
        val addresses = home.bluetoothDevices.mapTo(mutableSetOf()) { it.address.uppercase() }
        return wifi || devices.any { it.address.uppercase() in addresses }
    }

    /**
     * Presence at [home]'s place after [fix], the same accuracy-aware way as
     * location reminders (ADR-0017): inside needs the fix within the radius
     * and its error no larger than the radius; away needs the whole error
     * circle beyond radius + hysteresis. Anything else, or a fix less accurate
     * than `maxFixAccuracyMeters`, keeps [before]. Without a place, [before].
     */
    public fun placePresence(
        home: GuardHome,
        fix: LocationFix,
        before: HomePresence,
        settings: GuardSettings,
    ): HomePresence {
        val place = home.place ?: return before
        if (fix.accuracyMeters > settings.maxFixAccuracyMeters) return before
        val distance = Geo.distanceMeters(fix.point, place)
        val accuracy = fix.accuracyMeters.toDouble()
        return when {
            distance <= home.radiusMeters && accuracy <= home.radiusMeters -> HomePresence.HOME
            distance - accuracy > home.radiusMeters + settings.exitHysteresisMeters -> HomePresence.AWAY
            else -> before
        }
    }
}
