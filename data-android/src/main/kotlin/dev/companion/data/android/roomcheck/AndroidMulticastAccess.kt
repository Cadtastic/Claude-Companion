package dev.companion.data.android.roomcheck

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import dev.companion.data.roomcheck.MulticastAccess
import java.io.IOException
import java.net.DatagramSocket
import java.net.NetworkInterface

/**
 * Wi-Fi network, socket binding and multicast lock for
 * [dev.companion.data.roomcheck.MulticastLanDiscovery] (F18, ADR-0024).
 * Needs `CHANGE_WIFI_MULTICAST_STATE` (a normal permission).
 */
class AndroidMulticastAccess(context: Context) : MulticastAccess {
    private val app = context.applicationContext
    private val connectivity: ConnectivityManager? = app.getSystemService(ConnectivityManager::class.java)
    private val wifi: WifiManager? = app.getSystemService(WifiManager::class.java)

    @Volatile private var wifiNetwork: Network? = null

    override fun wifiInterface(): NetworkInterface? {
        val manager = connectivity ?: return null

        @Suppress("DEPRECATION") // allNetworks: the default network may be mobile data, so look at every one.
        val network =
            manager.allNetworks.firstOrNull { network ->
                // A VPN lists its underlying Wi-Fi as a transport too; its tunnel carries no local multicast.
                manager.getNetworkCapabilities(network)?.let { caps ->
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                        !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                } == true
            }
        wifiNetwork = network
        val name = network?.let { manager.getLinkProperties(it)?.interfaceName } ?: return null
        return try {
            NetworkInterface.getByName(name)?.takeIf { it.isUp && it.supportsMulticast() }
        } catch (_: IOException) {
            null
        }
    }

    override fun bindToWifi(socket: DatagramSocket) {
        wifiNetwork?.bindSocket(socket)
    }

    override fun acquireMulticastLock(): AutoCloseable {
        val lock = wifi?.createMulticastLock(LOCK_TAG)?.apply {
            setReferenceCounted(false)
            acquire()
        }
        return AutoCloseable { lock?.takeIf { it.isHeld }?.release() }
    }

    private companion object {
        const val LOCK_TAG = "companion:roomcheck"
    }
}
