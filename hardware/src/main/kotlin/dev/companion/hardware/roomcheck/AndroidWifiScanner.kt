package dev.companion.hardware.roomcheck

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import dev.companion.domain.model.JoinedWifi
import dev.companion.domain.model.WifiNetwork
import dev.companion.domain.model.WifiScan
import dev.companion.domain.model.WifiScanStatus
import dev.companion.domain.model.WifiSecurity
import dev.companion.domain.port.WifiScanner
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Wi-Fi scans through [WifiManager] for the room check (F18, ADR-0024).
 * An ordinary scan, as the Wi-Fi settings page does: Android may send its
 * usual broadcast probe requests, but the launcher never joins or contacts a
 * network.
 *
 * Android allows four scans per two minutes in the foreground; when it
 * refuses, the last results the system holds are returned as
 * [WifiScanStatus.CACHED]. Needs `ACCESS_FINE_LOCATION` (runtime),
 * `ACCESS_WIFI_STATE` and `CHANGE_WIFI_STATE`, and location turned on.
 */
class AndroidWifiScanner(context: Context) : WifiScanner {
    private val app = context.applicationContext
    private val wifi: WifiManager? = app.getSystemService(WifiManager::class.java)
    private val location: LocationManager? = app.getSystemService(LocationManager::class.java)

    // Fine location is checked at runtime below and declared by the app (location reminders).
    @SuppressLint("MissingPermission")
    override suspend fun scan(timeoutMs: Long): WifiScan {
        val manager = wifi ?: return WifiScan(WifiScanStatus.UNAVAILABLE)
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return WifiScan(WifiScanStatus.NO_PERMISSION)
        }
        if (location?.isLocationEnabled == false) return WifiScan(WifiScanStatus.LOCATION_OFF)
        if (!manager.isWifiEnabled) return WifiScan(WifiScanStatus.WIFI_OFF)

        val fresh = withTimeoutOrNull(timeoutMs) { awaitFreshScan(manager) } == true
        return try {
            WifiScan(
                status = if (fresh) WifiScanStatus.FRESH else WifiScanStatus.CACHED,
                networks = manager.scanResults.orEmpty().map { it.toNetwork() },
                joined = joined(manager),
            )
        } catch (_: SecurityException) {
            WifiScan(WifiScanStatus.NO_PERMISSION)
        }
    }

    /** `true` when a new scan finished; `false` when Android refused or the scan failed. */
    @SuppressLint("MissingPermission") // Only called from scan(), after the location check.
    private suspend fun awaitFreshScan(manager: WifiManager): Boolean = suspendCancellableCoroutine { cont ->
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    runCatching { app.unregisterReceiver(this) }
                    if (cont.isActive) cont.resume(intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false))
                }
            }
        app.registerReceiver(
            receiver,
            IntentFilter(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION),
            Context.RECEIVER_NOT_EXPORTED,
        )
        cont.invokeOnCancellation { runCatching { app.unregisterReceiver(receiver) } }
        @Suppress("DEPRECATION") // Still the only way for an app to ask for a scan; throttled as documented.
        val started = runCatching { manager.startScan() }.getOrDefault(false)
        if (!started) {
            runCatching { app.unregisterReceiver(receiver) }
            if (cont.isActive) cont.resume(false)
        }
    }

    @Suppress("DEPRECATION") // ScanResult.SSID: wifiSsid gives the same text with quotes and hex to unpick.
    private fun ScanResult.toNetwork(): WifiNetwork = WifiNetwork(
        ssid = SSID.orEmpty(),
        bssid = BSSID.orEmpty().lowercase(),
        security = WifiSecurity.fromCapabilities(capabilities.orEmpty()),
        signalDbm = level,
        frequencyMhz = frequency,
    )

    @Suppress("DEPRECATION") // connectionInfo: the replacement needs a network callback with location info.
    private fun joined(manager: WifiManager): JoinedWifi? {
        val info = manager.connectionInfo ?: return null
        val bssid = info.bssid?.lowercase()?.takeUnless { it == REDACTED_BSSID }
        val ssid = info.ssid?.removeSurrounding("\"")?.takeUnless { it == WifiManager.UNKNOWN_SSID || it.isEmpty() }
        return if (bssid == null && ssid == null) null else JoinedWifi(ssid.orEmpty(), bssid)
    }

    private companion object {
        /** What Android reports instead of a BSSID when it is hidden or not connected. */
        const val REDACTED_BSSID = "02:00:00:00:00:00"
    }
}
