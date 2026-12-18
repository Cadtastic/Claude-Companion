package dev.companion.hardware.guard

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import dev.companion.domain.port.WifiPresence
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest

/**
 * The connected Wi-Fi network's name, for the guard's home rule (F12,
 * ADR-0020). No scanning: the system calls back when Wi-Fi connects,
 * changes or drops.
 *
 * Android 14 only reveals the SSID with precise location access, and only
 * to a callback registered with `FLAG_INCLUDE_LOCATION_INFO`. Without it the
 * name reads as unknown and this reports null, so a Wi-Fi rule then never
 * matches. A callback keeps what it was registered with, so [refresh]
 * registers a new one after a permission change. Needs
 * `ACCESS_NETWORK_STATE` (normal).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AndroidWifiPresence(context: Context) : WifiPresence {
    private val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
    private val generation = MutableStateFlow(0)

    override val connectedSsid: Flow<String?> =
        generation.flatMapLatest { callbacks() }.distinctUntilChanged()

    override fun refresh() {
        generation.value++
    }

    private fun callbacks(): Flow<String?> = callbackFlow {
        val callback =
            object : ConnectivityManager.NetworkCallback(
                ConnectivityManager.NetworkCallback.FLAG_INCLUDE_LOCATION_INFO,
            ) {
                @Volatile private var current: Network? = null

                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                    current = network
                    trySend(ssidOf(caps))
                }

                override fun onLost(network: Network) {
                    if (network != current) return
                    current = null
                    trySend(null)
                }
            }
        // Nothing arrives while Wi-Fi is off, so start from "not connected".
        trySend(null)
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        manager.registerNetworkCallback(request, callback)
        awaitClose { manager.unregisterNetworkCallback(callback) }
    }.conflate()

    private fun ssidOf(caps: NetworkCapabilities): String? {
        val raw = (caps.transportInfo as? WifiInfo)?.ssid ?: return null
        if (raw == WifiManager.UNKNOWN_SSID) return null
        // A UTF-8 name comes wrapped in quotes; a hex name does not.
        return raw.removeSurrounding("\"").takeIf { it.isNotBlank() }
    }
}
