package dev.companion.hardware.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import android.os.CancellationSignal
import dev.companion.domain.model.FixQuality
import dev.companion.domain.model.FixRequest
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationFix
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.port.LocationSource
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executor
import kotlin.coroutines.resume

/**
 * Location from the platform [LocationManager] only: no Google Play services
 * (F11, ADR-0006, ADR-0017). On a de-Googled GSI the fused provider (AOSP's,
 * Android 12+) or GPS is what's usually there; a network provider exists only
 * if the user installed one.
 *
 * The quality in a [FixRequest] picks the provider: satellite fixes for
 * [FixQuality.HIGH], otherwise the fused or network provider if present,
 * falling back to GPS. The fused provider also honours the quality hint.
 */
class AndroidLocationSource(private val context: Context) : LocationSource {
    private val manager: LocationManager = context.getSystemService(LocationManager::class.java)

    // Callbacks only hand data to a channel or a continuation; running them inline is enough.
    private val direct = Executor { it.run() }

    override fun statusChanges(): Flow<LocationStatus> = callbackFlow {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    trySend(status())
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(LocationManager.PROVIDERS_CHANGED_ACTION)
                addAction(LocationManager.MODE_CHANGED_ACTION)
            }
        context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        trySend(status())
        awaitClose { context.unregisterReceiver(receiver) }
    }.distinctUntilChanged()

    override fun status(): LocationStatus = when {
        !hasPermission() -> LocationStatus.NO_PERMISSION
        !manager.isLocationEnabled -> LocationStatus.DISABLED
        enabledProviders().isEmpty() -> LocationStatus.NO_PROVIDER
        else -> LocationStatus.READY
    }

    // status() checks the permission first, and a revocation in between is caught.
    @SuppressLint("MissingPermission")
    override fun fixes(request: FixRequest): Flow<LocationFix> {
        if (status() != LocationStatus.READY) return emptyFlow()
        if (providerFor(request.quality) == null) return emptyFlow()
        return callbackFlow {
            lateinit var listener: LocationListener

            // Registers on the best enabled provider; closes the flow when none is left.
            fun register() {
                val provider = providerFor(request.quality)
                if (provider == null || status() != LocationStatus.READY) {
                    close()
                    return
                }
                try {
                    manager.requestLocationUpdates(provider, request.toPlatform(), direct, listener)
                } catch (_: SecurityException) {
                    // Permission revoked between the check and the call.
                    close()
                }
            }

            listener =
                object : LocationListener {
                    override fun onLocationChanged(location: Location) {
                        trySend(location.toFix())
                    }

                    // One provider was switched off: move to another, or report that location went away.
                    override fun onProviderDisabled(provider: String) {
                        manager.removeUpdates(this)
                        register()
                    }

                    override fun onProviderEnabled(provider: String) = Unit
                }
            register()
            awaitClose { manager.removeUpdates(listener) }
        }
    }

    @SuppressLint("MissingPermission")
    override suspend fun currentFix(timeoutMs: Long): LocationFix? {
        if (status() != LocationStatus.READY) return null
        // Fused first: GPS alone may never fix indoors, where places are often saved.
        val enabled = enabledProviders()
        val provider = SINGLE_FIX_ORDER.firstOrNull { it in enabled } ?: return null
        return withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val cancel = CancellationSignal()
                continuation.invokeOnCancellation { cancel.cancel() }
                try {
                    manager.getCurrentLocation(provider, cancel, direct) { location ->
                        if (continuation.isActive) continuation.resume(location?.toFix())
                    }
                } catch (_: SecurityException) {
                    continuation.resume(null)
                }
            }
        }
    }

    private fun hasPermission(): Boolean =
        context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun enabledProviders(): Set<String> =
        PROVIDERS.filter { manager.hasProvider(it) && manager.isProviderEnabled(it) }.toSet()

    private fun providerFor(quality: FixQuality): String? {
        val enabled = enabledProviders()
        val preference =
            when (quality) {
                // Fused uses satellites at high accuracy but also fixes indoors, where GPS alone may never.
                FixQuality.HIGH -> listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER)
                FixQuality.BALANCED, FixQuality.LOW_POWER ->
                    listOf(
                        LocationManager.FUSED_PROVIDER,
                        LocationManager.NETWORK_PROVIDER,
                        LocationManager.GPS_PROVIDER,
                    )
            }
        return preference.firstOrNull { it in enabled }
    }

    private fun FixRequest.toPlatform(): LocationRequest = LocationRequest
        .Builder(intervalMs)
        .setQuality(
            when (quality) {
                FixQuality.HIGH -> LocationRequest.QUALITY_HIGH_ACCURACY
                FixQuality.BALANCED -> LocationRequest.QUALITY_BALANCED_POWER_ACCURACY
                FixQuality.LOW_POWER -> LocationRequest.QUALITY_LOW_POWER
            },
        ).setMinUpdateDistanceMeters(minDistanceMeters)
        .build()

    private fun Location.toFix(): LocationFix = LocationFix(
        point = GeoPoint(latitude, longitude),
        accuracyMeters = if (hasAccuracy()) accuracy else Float.MAX_VALUE,
        timeMillis = time,
    )

    private companion object {
        val SINGLE_FIX_ORDER =
            listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        val PROVIDERS =
            listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
    }
}
