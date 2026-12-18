package dev.companion.app.panic

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import dev.companion.domain.model.LocationStatus
import dev.companion.domain.panic.PanicButton
import dev.companion.domain.port.LocationSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps the launcher alive, and its location access working with the screen
 * off, while a panic alert runs (F17, ADR-0023), including a duress alert
 * that the screen hides. A foreground service of type `location` (when
 * location is allowed) and `dataSync`, started while the launcher is visible.
 *
 * Sticky: if Android stops the process mid-alert, it restarts the service,
 * which resumes the persisted alert, then stops once nothing runs. In
 * discreet mode the notification says nothing about an alert.
 */
@AndroidEntryPoint
class PanicService : Service() {
    @Inject
    lateinit var panic: PanicButton

    @Inject
    lateinit var location: LocationSource

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val types =
            if (location.status() == LocationStatus.READY) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            }
        try {
            startForeground(ONGOING_ID, ongoingNotification(panic.currentSettings.discreet), types)
        } catch (e: RuntimeException) {
            // Started from the background, or a type was not allowed: the alert still runs while the process lives.
            Log.w(TAG, "Panic service not started: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (watch?.isActive != true) {
            watch =
                scope.launch {
                    // After a restart by the system, pick the alert up again before deciding whether to stay.
                    panic.resume()
                    panic.running.first { !it }
                    stopSelf()
                }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ongoingNotification(discreet: Boolean): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Background work", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while the launcher keeps working in the background"
            },
        )
        val open =
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
        val (title, text) =
            if (discreet) {
                "Companion" to "Working in the background"
            } else {
                "Panic alert active" to "Sending your location to your contacts"
            }
        return Notification
            .Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val TAG = "Panic"
        private const val ONGOING_ID = 23
        private const val CHANNEL_ID = "background_work"

        /** Starts the service. Works only while the launcher is in the foreground. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, PanicService::class.java))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not start the panic service: ${e.javaClass.simpleName}")
            }
        }
    }
}
