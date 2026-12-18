package dev.companion.hardware.guard

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.util.Log
import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.port.BluetoothPresence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bluetooth devices connected right now, for the guard's home rule (F12,
 * ADR-0020). No scanning, so no battery cost.
 *
 * Each collection starts from the devices the audio profiles (A2DP and
 * headset) report as connected, then follows the system's ACL connect and
 * disconnect broadcasts. A connected device on another profile (a watch,
 * say) is only seen at its next connect. One shared subscription in
 * [scope] serves every collector, so all of them agree.
 *
 * Needs `BLUETOOTH_CONNECT` (runtime). Without it, reports nothing; [refresh]
 * starts over after it is granted.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AndroidBluetoothPresence(context: Context, scope: CoroutineScope) : BluetoothPresence {
    private val app = context.applicationContext
    private val generation = MutableStateFlow(0)

    override val connectedDevices: Flow<Set<BluetoothDeviceRef>> =
        generation
            .flatMapLatest { devices() }
            .distinctUntilChanged()
            // Never let a failure end the shared flow (subscribers would wait forever), and never replay a
            // device set from before sharing stopped: it may show a home device that is long gone.
            .retryWhen { e, _ ->
                Log.w(TAG, "Bluetooth presence failed: ${e.javaClass.simpleName}")
                delay(RETRY_DELAY_MS)
                true
            }.shareIn(scope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS, replayExpirationMillis = 0), replay = 1)

    override fun refresh() {
        generation.value++
    }

    private fun devices(): Flow<Set<BluetoothDeviceRef>> = callbackFlow {
        if (!permitted()) {
            trySend(emptySet())
            awaitClose()
            return@callbackFlow
        }
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
        // Profile callbacks and the broadcast both arrive on the main thread.
        val connected = linkedMapOf<String, BluetoothDeviceRef>()
        fun publish() {
            trySend(connected.values.toSet())
        }

        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val device =
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                            ?: return
                    val ref = refOf(device) ?: return
                    when (intent.action) {
                        BluetoothDevice.ACTION_ACL_CONNECTED -> connected[ref.address] = ref
                        BluetoothDevice.ACTION_ACL_DISCONNECTED -> connected.remove(ref.address)
                        else -> return
                    }
                    publish()
                }
            }
        val proxies = CopyOnWriteArrayList<Pair<Int, BluetoothProfile>>()

        val closed = AtomicBoolean(false)
        val seed =
            object : BluetoothProfile.ServiceListener {
                // Only reached after permitted(); a later revocation throws and is caught.
                @SuppressLint("MissingPermission")
                override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                    if (closed.get()) {
                        // Connected after collection ended: nothing will close it later.
                        adapter?.closeProfileProxy(profile, proxy)
                        return
                    }
                    proxies += profile to proxy
                    try {
                        proxy.connectedDevices.mapNotNull(::refOf).forEach { connected[it.address] = it }
                        publish()
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Connected devices unreadable: ${e.javaClass.simpleName}")
                    }
                }

                override fun onServiceDisconnected(profile: Int) = Unit
            }
        publish()
        val filter =
            IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
            }
        // System broadcasts still reach a not-exported receiver.
        app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        adapter?.getProfileProxy(app, seed, BluetoothProfile.A2DP)
        adapter?.getProfileProxy(app, seed, BluetoothProfile.HEADSET)
        awaitClose {
            closed.set(true)
            app.unregisterReceiver(receiver)
            proxies.forEach { (profile, proxy) -> adapter?.closeProfileProxy(profile, proxy) }
        }
    }.conflate()

    private fun permitted(): Boolean =
        app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    // Only called after permitted(); a revocation since then throws SecurityException, caught below.
    @SuppressLint("MissingPermission")
    private fun refOf(device: BluetoothDevice): BluetoothDeviceRef? = try {
        val address = device.address ?: return null
        BluetoothDeviceRef(address.uppercase(), device.name?.takeIf { it.isNotBlank() } ?: address)
    } catch (e: SecurityException) {
        // Permission withdrawn while collecting.
        Log.w(TAG, "Bluetooth device unreadable: ${e.javaClass.simpleName}")
        null
    }

    private companion object {
        const val TAG = "GuardBluetooth"
        const val STOP_TIMEOUT_MS = 5_000L
        const val RETRY_DELAY_MS = 30_000L
    }
}
