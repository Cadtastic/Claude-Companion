package dev.companion.domain.port

import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.model.GuardState
import kotlinx.coroutines.flow.Flow

/** The guard's switch position and home rules, kept sealed on the device (F12, ADR-0020). */
public interface GuardStore {
    /** The current state on collection, then every change. */
    public val state: Flow<GuardState>

    /**
     * Applies [change] to the current state atomically and persists the
     * result. Returns the saved state. [change] must be pure: it may be retried.
     */
    public suspend fun update(change: (GuardState) -> GuardState): GuardState

    /** Turns the guard off, forgets every home rule and destroys the encryption key. */
    public suspend fun clearAll()
}

/** The Wi-Fi network the device is connected to. Needs location access on Android 14. */
public interface WifiPresence {
    /** The connected network's SSID on collection, then each change; null when not on Wi-Fi or unreadable. */
    public val connectedSsid: Flow<String?>

    /** Reads again after a permission change; collectors then see the fresh value. */
    public fun refresh() {}
}

/** Bluetooth devices connected right now. */
public interface BluetoothPresence {
    /** Connected devices on collection, then each change; empty without Bluetooth or its permission. */
    public val connectedDevices: Flow<Set<BluetoothDeviceRef>>

    /** Reads again after a permission change; collectors then see the fresh value. */
    public fun refresh() {}
}

/**
 * A battery-heavy privacy or security feature that runs only while the
 * guard is active and its own switch in `config/guard.json` is on. Bind
 * implementations into the app's set of guarded features; `GuardRuntime`
 * starts and cancels them.
 */
public interface GuardedFeature {
    /** Stable id, used as the key in `guard.json` `features`. */
    public val id: String

    /**
     * Does the feature's work until cancelled. Returning early means "nothing
     * to do"; it is started again the next time the guard turns on. Throwing
     * is reported and treated the same way.
     */
    public suspend fun run()
}
