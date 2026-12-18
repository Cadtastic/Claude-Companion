package dev.companion.app.guard

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import dev.companion.domain.guard.GuardPolicy
import dev.companion.domain.guard.GuardRuntime
import dev.companion.domain.model.GuardReason
import dev.companion.domain.model.GuardStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps the security guard running with the screen off (F12, ADR-0020): home
 * detection for auto mode and every guarded feature. A foreground service of
 * type `location`, started while the launcher is visible, like the location
 * reminder watcher (ADR-0017), so background location is never requested.
 * Also of type `connectedDevice` when Bluetooth is allowed, for the tracker
 * watch (ADR-0026).
 *
 * It stops itself when the switch is turned off, and is not sticky.
 */
@AndroidEntryPoint
class GuardService : Service() {
    @Inject
    lateinit var runtime: GuardRuntime

    @Inject
    lateinit var policy: GuardPolicy

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null

    @Volatile private var lastStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        try {
            startForeground(ONGOING_ID, notification(null), foregroundTypes())
        } catch (e: RuntimeException) {
            // Missing location permission, or started from the background: nothing to do until next time.
            Log.w(TAG, "Guard not started: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (work?.isActive != true) {
            work =
                scope.launch {
                    try {
                        val status = launch { policy.status.collect { show(it) } }
                        // Switched off and straight back on while finishing: keep going rather than stop.
                        do {
                            runtime.run()
                        } while (runtime.needed.first())
                        status.cancel()
                        Log.i(TAG, "Guard switched off")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        // Never log the home; the type is enough. The launcher starts the guard again when shown.
                        Log.w(TAG, "Guard stopped: ${e.javaClass.simpleName}")
                    }
                    // Not if a start arrived since: that request wants the guard running.
                    stopSelfResult(lastStartId)
                }
        }
        return START_NOT_STICKY
    }

    /**
     * Location always (home detection, ADR-0020). Connected device too once a Bluetooth permission is granted:
     * the tracker watch scans and may connect to a tag (ADR-0026). Android refuses that type without one.
     */
    private fun foregroundTypes(): Int {
        val bluetooth =
            listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT).any {
                checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
            }
        return if (bluetooth) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun show(status: GuardStatus) {
        getSystemService(NotificationManager::class.java).notify(ONGOING_ID, notification(status))
    }

    private fun notification(status: GuardStatus?): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(ONGOING_CHANNEL_ID, "Security guard", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while the security guard is switched on"
            },
        )
        val open =
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
        return Notification
            .Builder(this, ONGOING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(if (status?.active == false) "Security guard paused" else "Security guard on")
            .setContentText(status?.let { reasonText(it.reason) } ?: "Starting")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    private fun reasonText(reason: GuardReason): String = when (reason) {
        GuardReason.AT_HOME -> "At home"
        GuardReason.AWAY -> "Away from home"
        GuardReason.NO_HOME_SET -> "No home set"
        GuardReason.HOME_UNKNOWN -> "Checking whether you're home"
        GuardReason.BATTERY_CRITICAL -> "Battery nearly empty"
        GuardReason.BATTERY_SAVER -> "Saving battery"
        GuardReason.SWITCHED_ON -> "Switched on"
        GuardReason.SWITCHED_OFF, GuardReason.DISABLED_IN_CONFIG -> "Stopping"
    }

    companion object {
        private const val TAG = "SecurityGuard"
        private const val ONGOING_ID = 20
        private const val ONGOING_CHANNEL_ID = "security_guard"

        /** Starts the guard. Call only while the launcher is in the foreground. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, GuardService::class.java))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not start the guard: ${e.javaClass.simpleName}")
            }
        }
    }
}
