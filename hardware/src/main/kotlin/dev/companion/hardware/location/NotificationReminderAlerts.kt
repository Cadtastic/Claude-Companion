package dev.companion.hardware.location

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.port.ReminderAlerts

/**
 * Shows a firing location reminder as a notification that opens the launcher
 * (F11, ADR-0017). Without notification permission the alert is skipped
 * silently; the spoken alert still plays.
 */
class NotificationReminderAlerts(private val context: Context) : ReminderAlerts {
    private val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    override suspend fun alert(reminder: LocationReminder, place: Place) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        ensureChannel(context)
        val title = if (place.transient) "Reminder" else "At ${place.name}"
        val notification =
            Notification
                .Builder(context, ALERT_CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_map)
                .setContentTitle(title)
                .setContentText(reminder.text)
                .setStyle(Notification.BigTextStyle().bigText(reminder.text))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(openLauncher())
                .build()
        manager.notify(reminder.id.hashCode(), notification)
    }

    private fun openLauncher(): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    companion object {
        const val ALERT_CHANNEL_ID: String = "location_reminders"

        fun ensureChannel(context: Context) {
            val channel =
                NotificationChannel(ALERT_CHANNEL_ID, "Location reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "A reminder you set for arriving at or leaving a place"
                }
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
