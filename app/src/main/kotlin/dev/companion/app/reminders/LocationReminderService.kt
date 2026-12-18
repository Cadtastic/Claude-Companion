package dev.companion.app.reminders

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
import dev.companion.domain.reminders.GeofenceMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Keeps the geofence watcher running while any location reminder waits
 * (F11, ADR-0017). A foreground service of type `location`, started while
 * the launcher is visible, keeps "while in use" location access after the
 * screen turns off, so background location permission is never needed.
 *
 * It stops itself when nothing is left to watch or location goes away, and
 * is not sticky: the launcher starts it again the next time it is shown.
 */
@AndroidEntryPoint
class LocationReminderService : Service() {
    @Inject
    lateinit var monitor: GeofenceMonitor

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watch: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            startForeground(ONGOING_ID, ongoingNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } catch (e: RuntimeException) {
            // Missing location permission, or started from the background: nothing to do until next time.
            Log.w(TAG, "Location watcher not started: ${e.javaClass.simpleName}")
            stopSelf()
            return START_NOT_STICKY
        }
        if (watch?.isActive != true) {
            watch =
                scope.launch {
                    val end = monitor.run()
                    Log.i(TAG, "Location watcher stopped: $end")
                    stopSelf()
                }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ongoingNotification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(ONGOING_CHANNEL_ID, "Watching places", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while a location reminder is waiting"
            },
        )
        val open =
            packageManager.getLaunchIntentForPackage(packageName)?.let {
                PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE)
            }
        return Notification
            .Builder(this, ONGOING_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_map)
            .setContentTitle("Location reminders on")
            .setContentText("Checking your position now and then")
            .setOngoing(true)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val TAG = "LocationReminders"
        private const val ONGOING_ID = 17
        private const val ONGOING_CHANNEL_ID = "location_watch"

        /** Starts the watcher. Call only while the launcher is in the foreground. */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, LocationReminderService::class.java))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not start the location watcher: ${e.javaClass.simpleName}")
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, LocationReminderService::class.java))
        }
    }
}
