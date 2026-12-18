package dev.companion.hardware.network

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.companion.domain.model.Connectivity
import dev.companion.domain.model.Transport
import dev.companion.domain.port.ConnectivityMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

/**
 * The default network from [ConnectivityManager] (F7, ADR-0018): no polling,
 * the system calls back on every change. Android's own Data Saver switch is
 * followed through `ACTION_RESTRICT_BACKGROUND_CHANGED`, which only reaches
 * receivers registered at runtime.
 *
 * Needs `ACCESS_NETWORK_STATE` (a normal permission, granted at install).
 */
class AndroidConnectivityMonitor(context: Context, scope: CoroutineScope) : ConnectivityMonitor {
    private val app = context.applicationContext
    private val manager = app.getSystemService(ConnectivityManager::class.java)

    override val connectivity: StateFlow<Connectivity> =
        callbackFlow {
            // Network callbacks and the broadcast arrive on different threads.
            val latest =
                object {
                    @Volatile var network: Network? = null

                    @Volatile var capabilities: NetworkCapabilities? = null
                }

            fun publish() {
                trySend(snapshot(latest.capabilities))
            }

            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        latest.network = network
                        latest.capabilities = caps
                        publish()
                    }

                    override fun onLost(network: Network) {
                        // A switch to another default network arrives as that network's capabilities;
                        // only the loss of the current one means offline.
                        if (network != latest.network) return
                        latest.network = null
                        latest.capabilities = null
                        publish()
                    }
                }
            val dataSaver =
                object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) = publish()
                }
            // System broadcasts still reach a not-exported receiver.
            app.registerReceiver(
                dataSaver,
                IntentFilter(ConnectivityManager.ACTION_RESTRICT_BACKGROUND_CHANGED),
                Context.RECEIVER_NOT_EXPORTED,
            )
            manager.registerDefaultNetworkCallback(callback)
            awaitClose {
                manager.unregisterNetworkCallback(callback)
                app.unregisterReceiver(dataSaver)
            }
        }.conflate()
            .distinctUntilChanged()
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                snapshot(manager.activeNetwork?.let(manager::getNetworkCapabilities)),
            )

    private fun snapshot(caps: NetworkCapabilities?): Connectivity = connectivityOf(
        caps?.let {
            NetworkFacts(
                wifi = it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI),
                cellular = it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR),
                ethernet = it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET),
                internet = it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET),
                validated = it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
                notMetered =
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) ||
                    it.hasCapability(NetworkCapabilities.NET_CAPABILITY_TEMPORARILY_NOT_METERED),
                notRoaming = it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING),
            )
        },
        // ENABLED or WHITELISTED both mean the user switched Data Saver on.
        systemDataSaver = manager.restrictBackgroundStatus != ConnectivityManager.RESTRICT_BACKGROUND_STATUS_DISABLED,
    )
}

/** What the platform says about one network, as plain values so the mapping can be unit-tested. */
internal data class NetworkFacts(
    val wifi: Boolean,
    val cellular: Boolean,
    val ethernet: Boolean,
    val internet: Boolean,
    val validated: Boolean,
    val notMetered: Boolean,
    val notRoaming: Boolean,
)

/** Maps the platform's view onto [Connectivity]; `null` facts mean no default network. */
internal fun connectivityOf(facts: NetworkFacts?, systemDataSaver: Boolean): Connectivity {
    if (facts == null) return Connectivity.OFFLINE.copy(systemDataSaver = systemDataSaver)
    val transport =
        when {
            facts.wifi -> Transport.WIFI
            facts.cellular -> Transport.CELLULAR
            facts.ethernet -> Transport.ETHERNET
            else -> Transport.OTHER
        }
    return Connectivity(
        transport = transport,
        hasInternet = facts.internet,
        validated = facts.internet && facts.validated,
        metered = !facts.notMetered,
        roaming = !facts.notRoaming,
        systemDataSaver = systemDataSaver,
    )
}
