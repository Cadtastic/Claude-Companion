package dev.companion.hardware.trackers

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.content.pm.PackageManager
import android.util.Log
import dev.companion.domain.model.SoundResult
import dev.companion.domain.port.TrackerSoundPlayer
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.reflect.KClass

/**
 * Asks a separated DULT tag to play its sound (F14, ADR-0026), using the
 * non-owner GATT service from the IETF DULT accessory protocol: connect,
 * subscribe to the non-owner characteristic's indications, write
 * `Sound_Start` (opcode 0x0300, little-endian) and read the
 * `Command_Response`. Tags only accept it while separated from their owner.
 *
 * Needs `BLUETOOTH_CONNECT`. Every step has a timeout, and the connection is
 * always closed: the tag keeps playing on its own.
 */
@SuppressLint("MissingPermission") // Checked before connecting.
class DultSoundPlayer(context: Context) : TrackerSoundPlayer {
    private val app = context.applicationContext

    private sealed interface Event {
        data class Connection(val connected: Boolean) : Event

        data class Discovered(val ok: Boolean) : Event

        data class DescriptorWritten(val ok: Boolean) : Event

        data class Written(val ok: Boolean) : Event

        class Indication(val value: ByteArray) : Event
    }

    override suspend fun playSound(address: String): SoundResult {
        if (app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            return SoundResult.NO_PERMISSION
        }
        val adapter = app.getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null || !adapter.isEnabled) return SoundResult.UNREACHABLE
        val device =
            try {
                // DULT tags use random (private) addresses.
                adapter.getRemoteLeDevice(address, BluetoothDevice.ADDRESS_TYPE_RANDOM)
            } catch (e: IllegalArgumentException) {
                return SoundResult.UNREACHABLE
            }
        val events = GattEvents()
        val callback =
            object : BluetoothGattCallback() {
                override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
                    events.post(Event.Connection(newState == BluetoothProfile.STATE_CONNECTED))
                }

                override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                    events.post(Event.Discovered(status == BluetoothGatt.GATT_SUCCESS))
                }

                override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
                    events.post(Event.DescriptorWritten(status == BluetoothGatt.GATT_SUCCESS))
                }

                override fun onCharacteristicWrite(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    status: Int,
                ) {
                    events.post(Event.Written(status == BluetoothGatt.GATT_SUCCESS))
                }

                override fun onCharacteristicChanged(
                    gatt: BluetoothGatt,
                    characteristic: BluetoothGattCharacteristic,
                    value: ByteArray,
                ) {
                    if (characteristic.uuid == NON_OWNER_CHARACTERISTIC) events.post(Event.Indication(value))
                }
            }
        val gatt =
            try {
                device.connectGatt(app, false, callback, BluetoothDevice.TRANSPORT_LE) ?: return SoundResult.UNREACHABLE
            } catch (e: SecurityException) {
                return SoundResult.NO_PERMISSION
            }
        return try {
            withTimeoutOrNull(TOTAL_TIMEOUT_MS) { converse(gatt, events) } ?: SoundResult.UNREACHABLE
        } catch (e: Disconnected) {
            SoundResult.UNREACHABLE
        } catch (e: SecurityException) {
            SoundResult.NO_PERMISSION
        } finally {
            try {
                gatt.disconnect()
                gatt.close()
            } catch (e: SecurityException) {
                Log.w(TAG, "GATT not closed cleanly")
            }
            events.close()
        }
    }

    private suspend fun converse(gatt: BluetoothGatt, events: GattEvents): SoundResult {
        if (!(events.awaitEvent(Event.Connection::class).connected)) return SoundResult.UNREACHABLE
        if (!gatt.discoverServices() || !events.awaitEvent(Event.Discovered::class).ok) return SoundResult.UNREACHABLE
        val characteristic =
            gatt.getService(NON_OWNER_SERVICE)?.getCharacteristic(NON_OWNER_CHARACTERISTIC)
                ?: return SoundResult.NOT_SUPPORTED

        // Subscribe to indications first, so the Command_Response is not missed.
        val descriptor = characteristic.getDescriptor(CCCD)
        if (descriptor != null && gatt.setCharacteristicNotification(characteristic, true)) {
            val queued =
                gatt.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_INDICATION_VALUE) ==
                    BluetoothStatusCodes.SUCCESS
            if (queued) events.awaitEvent(Event.DescriptorWritten::class)
        }

        val command = byteArrayOf((SOUND_START and 0xFF).toByte(), (SOUND_START shr 8).toByte())
        val queued =
            gatt.writeCharacteristic(characteristic, command, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) ==
                BluetoothStatusCodes.SUCCESS
        if (!queued || !events.awaitEvent(Event.Written::class).ok) return SoundResult.REFUSED

        // A tag that answers says whether it accepted; one that does not is assumed to be playing.
        val response =
            withTimeoutOrNull(RESPONSE_TIMEOUT_MS) {
                var indication: Event.Indication
                do {
                    indication = events.awaitEvent(Event.Indication::class)
                } while (indication.value.opcode() != COMMAND_RESPONSE)
                indication.value
            } ?: return SoundResult.STARTED
        // Command_Response operands: the command's opcode, then a 16-bit status (0 = success).
        return if (response.size >= 6 && response.u16(4) == 0) SoundResult.STARTED else SoundResult.REFUSED
    }

    /**
     * GATT callbacks in arrival order. Android does not promise that a write's
     * callback comes before an indication the tag sends straight after it, so
     * events that arrive early are kept for the step that wants them.
     */
    private class GattEvents {
        private val channel = Channel<Event>(Channel.UNLIMITED)
        private val early = ArrayDeque<Event>()

        fun post(event: Event) {
            channel.trySend(event)
        }

        fun close() {
            channel.close()
        }

        /** The next event of type [T]; a disconnect on the way fails the conversation. */
        suspend fun <T : Event> awaitEvent(type: KClass<T>): T {
            val index = early.indexOfFirst { type.isInstance(it) }
            if (index >= 0) return type.java.cast(early.removeAt(index))
            while (true) {
                val event = channel.receive()
                if (type.isInstance(event)) return type.java.cast(event)
                if (event is Event.Connection && !event.connected) throw Disconnected()
                early.addLast(event)
            }
        }
    }

    private class Disconnected : RuntimeException()

    private fun ByteArray.opcode(): Int = if (size >= 2) u16(0) else -1

    private fun ByteArray.u16(offset: Int): Int =
        (this[offset].toInt() and 0xFF) or ((this[offset + 1].toInt() and 0xFF) shl 8)

    private companion object {
        const val TAG = "DultSound"
        const val TOTAL_TIMEOUT_MS = 20_000L
        const val RESPONSE_TIMEOUT_MS = 3_000L
        const val SOUND_START = 0x0300
        const val COMMAND_RESPONSE = 0x0302

        /** DULT non-owner service and characteristic (draft-ledvina-apple-google-unwanted-trackers). */
        val NON_OWNER_SERVICE: UUID = UUID.fromString("15190001-12F4-C226-88ED-2AC5579F2A85")
        val NON_OWNER_CHARACTERISTIC: UUID = UUID.fromString("8E0C0001-1D68-FB92-BF61-48377421680E")

        /** Client Characteristic Configuration descriptor. */
        val CCCD: UUID = UUID.fromString("00002902-0000-1000-8000-00805F9B34FB")
    }
}
