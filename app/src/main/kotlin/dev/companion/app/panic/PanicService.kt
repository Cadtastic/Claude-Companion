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
import kotlinx.coroutines.cancelChildren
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
 * which resumes the persisted alert, then stops once nothing runs or is
 * still owed. The notification names the alert only while the alert screen
 * shows it too: never in discreet mode or after a duress PIN.
 */
@AndroidEntryPoint
class PanicService : Service() {
    @Inject
    lateinit var panic: PanicButton

    @Inject
    lateinit var location: LocationSource

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watch: Job? = null

    @Volatile
    private var latestStartId = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        // Always start with the neutral text: it is replaced at once if an alert is visible, and a hidden
        // duress alert must never show anything else.
        if (!startInForeground(ongoingNotification(alertVisible = false))) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (watch?.isActive != true) {
            watch =
                scope.launch {
                    // After a restart by the system, pick the alert up again before deciding whether to stay.
                    panic.resume()
                    launch {
                        panic.visible.collect { visible ->
                            val loud = visible && !panic.currentSettings.discreet
                            getSystemService(NotificationManager::class.java)
                                .notify(ONGOING_ID, ongoingNotification(alertVisible = loud))
                        }
                    }
                    // A new alert may start between the check and the stop: stopSelf(latest id) then does nothing,
                    // and this keeps watching.
                    while (true) {
                        panic.running.first { !it }
                        if (stopSelfResult(latestStartId)) break
                    }
                    coroutineContext.cancelChildren()
                }
        }
        return START_STICKY
    }

    /**
     * Location type only when location is allowed and Android lets it start (a restart by the system in the
     * background may not); otherwise data sync alone, so the alert keeps its service either way.
     */
    private fun startInForeground(notification: Notification): Boolean {
        val withLocation = ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION or ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        if (location.status() == LocationStatus.READY) {
            try {
                startForeground(ONGOING_ID, notification, withLocation)
                return true
            } catch (e: RuntimeException) {
                Log.w(TAG, "Panic service without location type: ${e.javaClass.simpleName}")
            }
        }
        return try {
            startForeground(ONGOING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            true
        } catch (e: RuntimeException) {
            // Started from the background: the alert still runs while the process lives.
            Log.w(TAG, "Panic service not started: ${e.javaClass.simpleName}")
            false
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun ongoingNotification(alertVisible: Boolean): Notification {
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
            if (alertVisible) {
                "Panic alert active" to "Sending your location to your contacts"
            } else {
                "Companion" to "Working in the background"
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

        /**
         * Starts the service. Android allows this only while the launcher is in the foreground; with the screen
         * off the alert still runs, unprotected, until the launcher is next shown (docs/panic.md#limits).
         */
        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, PanicService::class.java))
            } catch (e: RuntimeException) {
                Log.w(TAG, "Could not start the panic service: ${e.javaClass.simpleName}")
            }
        }
    }
}
