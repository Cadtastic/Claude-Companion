package dev.companion.hardware.trackers

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import dev.companion.domain.model.BleAdvert
import dev.companion.domain.model.ScanPower
import dev.companion.domain.model.ScannerStatus
import dev.companion.domain.port.TrackerScanner
import dev.companion.domain.trackers.TrackerAdvertParser
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow

/**
 * Passive Bluetooth LE scan for tracker advertisements (F14, ADR-0026).
 *
 * Filters run in the controller where it supports them, one per tracker
 * format, so the CPU wakes only for tags and Android keeps delivering
 * results with the screen off (it stops unfiltered scans then). Batched
 * delivery is used only when the controller can batch on its own.
 *
 * Needs `BLUETOOTH_SCAN` and, because the launcher does not claim
 * `neverForLocation` (that flag makes Android drop beacon-like adverts,
 * including Find Hub's), precise location too.
 */
class AndroidTrackerScanner(context: Context) : TrackerScanner {
    private val app = context.applicationContext

    override fun status(): ScannerStatus {
        val adapter = adapter() ?: return ScannerStatus.UNSUPPORTED
        if (!app.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) return ScannerStatus.UNSUPPORTED
        if (!permitted()) return ScannerStatus.NO_PERMISSION
        return if (adapter.isEnabled) ScannerStatus.READY else ScannerStatus.BLUETOOTH_OFF
    }

    @SuppressLint("MissingPermission") // Checked in permitted() before every use.
    override fun scan(power: ScanPower, reportDelayMs: Long): Flow<BleAdvert> = callbackFlow {
        val adapter = adapter()
        val scanner = adapter?.takeIf { it.isEnabled && permitted() }?.bluetoothLeScanner
        if (scanner == null) {
            close()
            return@callbackFlow
        }
        val callback =
            object : ScanCallback() {
                override fun onScanResult(callbackType: Int, result: ScanResult) {
                    result.toAdvert()?.let { trySend(it) }
                }

                override fun onBatchScanResults(results: MutableList<ScanResult>) {
                    results.forEach { result -> result.toAdvert()?.let { trySend(it) } }
                }

                override fun onScanFailed(errorCode: Int) {
                    Log.w(TAG, "Tracker scan failed: $errorCode")
                    close()
                }
            }
        // Bluetooth switched off mid-scan: end the flow so the watch waits and checks again.
        val stateReceiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.STATE_OFF)
                    if (state != BluetoothAdapter.STATE_ON) close()
                }
            }
        app.registerReceiver(
            stateReceiver,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            Context.RECEIVER_NOT_EXPORTED,
        )
        val batching = reportDelayMs > 0 && adapter.isOffloadedScanBatchingSupported
        val settings =
            ScanSettings
                .Builder()
                .setScanMode(
                    if (power ==
                        ScanPower.BALANCED
                    ) {
                        ScanSettings.SCAN_MODE_BALANCED
                    } else {
                        ScanSettings.SCAN_MODE_LOW_POWER
                    },
                ).setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                .setReportDelay(if (batching) reportDelayMs else 0L)
                .build()
        try {
            scanner.startScan(FILTERS, settings, callback)
        } catch (e: RuntimeException) {
            // Permission revoked or the stack is restarting.
            Log.w(TAG, "Tracker scan not started: ${e.javaClass.simpleName}")
            app.unregisterReceiver(stateReceiver)
            close()
            return@callbackFlow
        }
        awaitClose {
            app.unregisterReceiver(stateReceiver)
            try {
                if (adapter.isEnabled && permitted()) scanner.stopScan(callback)
            } catch (e: RuntimeException) {
                Log.w(TAG, "Tracker scan not stopped cleanly: ${e.javaClass.simpleName}")
            }
        }
    }.buffer(BUFFER, BufferOverflow.DROP_OLDEST)

    private fun adapter(): BluetoothAdapter? = app.getSystemService(BluetoothManager::class.java)?.adapter

    private fun permitted(): Boolean =
        app.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) == PackageManager.PERMISSION_GRANTED &&
            app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val TAG = "TrackerScanner"
        const val BUFFER = 256

        val FILTERS: List<ScanFilter> =
            listOf(
                // Apple offline finding (type 0x12), separated or near the owner.
                ScanFilter
                    .Builder()
                    .setManufacturerData(
                        TrackerAdvertParser.APPLE_COMPANY_ID,
                        byteArrayOf(TrackerAdvertParser.APPLE_OFFLINE_FINDING_TYPE.toByte()),
                        byteArrayOf(0xFF.toByte()),
                    ).build(),
                // IETF DULT, any maker.
                serviceDataFilter(TrackerAdvertParser.DULT_SERVICE_UUID),
                // Find Hub frames 0x40 and 0x41 only, not Eddystone beacons on the same UUID.
                ScanFilter
                    .Builder()
                    .setServiceData(
                        BleUuids.from16(TrackerAdvertParser.FIND_HUB_SERVICE_UUID),
                        byteArrayOf(TrackerAdvertParser.FIND_HUB_FRAME.toByte()),
                        byteArrayOf(0xFE.toByte()),
                    ).build(),
                serviceDataFilter(TrackerAdvertParser.SMARTTAG_SERVICE_UUID),
                ScanFilter.Builder().setServiceUuid(BleUuids.from16(TrackerAdvertParser.TILE_SERVICE_UUID)).build(),
                serviceDataFilter(TrackerAdvertParser.TILE_SERVICE_UUID),
            )

        /** Matches any advert carrying service data for [uuid16]. */
        fun serviceDataFilter(uuid16: Int): ScanFilter =
            ScanFilter.Builder().setServiceData(BleUuids.from16(uuid16), ByteArray(0)).build()

        fun ScanResult.toAdvert(): BleAdvert? {
            val record = scanRecord ?: return null
            val manufacturer = buildMap<Int, ByteArray> {
                val data = record.manufacturerSpecificData ?: return@buildMap
                for (i in 0 until data.size()) put(data.keyAt(i), data.valueAt(i))
            }
            val service = buildMap<Int, ByteArray> {
                record.serviceData?.forEach { (uuid, bytes) -> BleUuids.to16(uuid)?.let { put(it, bytes) } }
            }
            val uuids = record.serviceUuids?.mapNotNull { BleUuids.to16(it) }?.toSet().orEmpty()
            // Batched results arrive late: date each by its own receive time.
            val ageMs = (SystemClock.elapsedRealtimeNanos() - timestampNanos) / 1_000_000
            return BleAdvert(
                address = device.address,
                rssi = rssi,
                timeMillis = System.currentTimeMillis() - ageMs.coerceAtLeast(0),
                manufacturerData = manufacturer,
                serviceData = service,
                serviceUuids = uuids,
            )
        }
    }
}
