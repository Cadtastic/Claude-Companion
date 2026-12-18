package dev.companion.hardware.guard

import android.Manifest
import android.bluetooth.BluetoothDevice
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.util.Log
import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.port.BluetoothPresence
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Bluetooth devices connected right now, for the guard's home rule (F12,
 * ADR-0020), from the system's ACL connect and disconnect broadcasts. No
 * scanning, so no battery cost.
 *
 * Android has no public call for "everything connected now", so a device
 * that connected before collection starts is only seen at its next
 * connect. The guard collects from its service, which starts with the
 * launcher, so this mostly matters right after an update or crash.
 *
 * Needs `BLUETOOTH_CONNECT` (runtime). Without it, reports nothing.
 */
class AndroidBluetoothPresence(context: Context) : BluetoothPresence {
    private val app = context.applicationContext

    override val connectedDevices: Flow<Set<BluetoothDeviceRef>> =
        callbackFlow {
            if (!permitted()) {
                trySend(emptySet())
                awaitClose()
                return@callbackFlow
            }
            val connected = linkedMapOf<String, BluetoothDeviceRef>()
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
                        trySend(connected.values.toSet())
                    }
                }
            trySend(emptySet())
            val filter =
                IntentFilter().apply {
                    addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                    addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                }
            // System broadcasts still reach a not-exported receiver; onReceive runs on the main thread.
            app.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            awaitClose { app.unregisterReceiver(receiver) }
        }.conflate().distinctUntilChanged()

    private fun permitted(): Boolean =
        app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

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
    }
}
