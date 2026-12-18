package dev.companion.hardware.trackers

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import dev.companion.domain.model.SuspectTracker
import dev.companion.domain.port.TrackerAlerts

/**
 * Alerts about a tracker that seems to be following you (F14, ADR-0026)
 * with a high-importance notification that opens the trackers screen.
 * Without notification permission nothing is shown; the screen still lists
 * the tag.
 */
class NotificationTrackerAlerts(private val context: Context) : TrackerAlerts {
    private val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    override suspend fun alert(suspect: SuspectTracker) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        ensureChannel(context)
        val minutes = ((suspect.lastSeenMillis - suspect.firstSeenMillis) / 60_000).coerceAtLeast(1)
        val text =
            "${suspect.kind.label} has moved with you for $minutes min, seen at ${suspect.places} places. " +
                "Open it to play a sound or learn what to do."
        val notification =
            Notification
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.stat_sys_warning)
                .setContentTitle("Unknown tracker with you")
                .setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setCategory(Notification.CATEGORY_ALARM)
                .setAutoCancel(true)
                .setContentIntent(openTrackers())
                .build()
        manager.notify(NOTIFICATION_TAG, suspect.id.hashCode(), notification)
    }

    private fun openTrackers(): PendingIntent? {
        val intent =
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
                putExtra(EXTRA_OPEN, OPEN_TRACKERS)
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            } ?: return null
        return PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    companion object {
        const val CHANNEL_ID: String = "unknown_trackers"
        private const val NOTIFICATION_TAG = "unknown_tracker"
        private const val REQUEST_CODE = 26

        /** Intent extra asking the launcher to open a screen. */
        const val EXTRA_OPEN: String = "dev.companion.OPEN"

        /** [EXTRA_OPEN] value for the trackers screen. */
        const val OPEN_TRACKERS: String = "trackers"

        fun ensureChannel(context: Context) {
            val channel =
                NotificationChannel(CHANNEL_ID, "Unknown trackers", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "A tracker that seems to be moving with you"
                }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
