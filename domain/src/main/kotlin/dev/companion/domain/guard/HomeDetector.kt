package dev.companion.domain.guard

import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.FixRequest
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.HomePresence
import dev.companion.domain.port.BluetoothPresence
import dev.companion.domain.port.GuardStore
import dev.companion.domain.port.LocationSource
import dev.companion.domain.port.WifiPresence
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest

/**
 * Decides whether the device is at home for the guard's auto mode (ADR-0020).
 *
 * Home Wi-Fi and Bluetooth are checked first because they cost nothing
 * extra. Losing them counts as leaving only after `awayGraceMs`, so a short
 * drop-out at home does not switch the guard on. Location fixes are
 * requested only while a home place is set and the radios do not already
 * say home, at `homeCheckIntervalMs` and low power.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class HomeDetector(
    private val store: GuardStore,
    private val wifi: WifiPresence,
    private val bluetooth: BluetoothPresence,
    private val location: LocationSource,
    private val settings: Flow<GuardSettings>,
) {
    /** Presence while collected; [HomePresence.UNKNOWN] when no home rule is set. */
    public val presence: Flow<HomePresence> =
        combine(
            store.state.map { it.home }.distinctUntilChanged(),
            // Only the home fields matter here: switching a feature on or off must not restart detection.
            settings.map { it.homeOnly() }.distinctUntilChanged(),
        ) { home, config ->
            home to config
        }.flatMapLatest { (home, config) -> presenceFor(home, config) }
            .distinctUntilChanged()

    private fun presenceFor(home: GuardHome, config: GuardSettings): Flow<HomePresence> {
        if (!home.isSet) return flowOf(HomePresence.UNKNOWN)
        val radio: Flow<Boolean?> = if (home.hasRadioRule) radioSaysHome(home, config.awayGraceMs) else flowOf(false)
        if (home.place != null) {
            // Undecided and "not home" both mean "ask the place": collapse them so the place watch (and what it
            // already knows) survives the radios deciding.
            return radio.map { it == true }.distinctUntilChanged().flatMapLatest { atHome ->
                if (atHome) flowOf(HomePresence.HOME) else placePresence(home, config)
            }
        }
        return radio.map { atHome ->
            when (atHome) {
                true -> HomePresence.HOME
                false -> HomePresence.AWAY
                null -> HomePresence.UNKNOWN
            }
        }
    }

    /** [GuardSettings] with everything but the home fields reset, so unrelated changes compare equal. */
    private fun GuardSettings.homeOnly(): GuardSettings =
        copy(enabled = true, pauseWhenCritical = true, pauseInSaver = false, features = emptyMap())

    /** Null until the radios have decided; false only once home has been gone for [graceMs]. */
    private fun radioSaysHome(home: GuardHome, graceMs: Long): Flow<Boolean?> =
        combine(wifi.connectedSsid, bluetooth.connectedDevices) { ssid, devices ->
            HomeRules.radioSaysHome(home, ssid, devices)
        }.distinctUntilChanged()
            .transformLatest<Boolean, Boolean?> { atHome ->
                if (!atHome) delay(graceMs)
                emit(atHome)
            }.onStart { emit(null) }
            .distinctUntilChanged()

    private fun placePresence(home: GuardHome, config: GuardSettings): Flow<HomePresence> = flow {
        var presence = HomePresence.UNKNOWN
        emit(presence)
        val request =
            FixRequest(
                intervalMs = config.homeCheckIntervalMs,
                minDistanceMeters = 0f,
                quality = FixQuality.LOW_POWER,
            )
        // Completes when location goes away; presence then stays what it was.
        location.fixes(request).collect { fix ->
            val next = HomeRules.placePresence(home, fix, presence, config)
            if (next != presence) {
                presence = next
                emit(next)
            }
        }
    }
}
