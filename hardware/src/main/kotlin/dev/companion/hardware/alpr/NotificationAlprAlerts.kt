package dev.companion.hardware.alpr

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import dev.companion.domain.model.AlprAlert
import dev.companion.domain.port.AlprAlerts

/**
 * Shows a plate-reader warning as a notification (F13, ADR-0027). One
 * notification is reused, so a drive past many cameras never piles them up.
 * Without notification permission it is skipped silently; the spoken
 * warning still plays. Carries the OpenStreetMap attribution the data's
 * licence (ODbL) asks for.
 */
class NotificationAlprAlerts(private val context: Context) : AlprAlerts {
    private val manager: NotificationManager = context.getSystemService(NotificationManager::class.java)

    override suspend fun show(alert: AlprAlert, text: String) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            return
        }
        ensureChannel()
        val notification =
            Notification
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_menu_camera)
                .setContentTitle(if (alert.count > 1) "Plate readers ahead" else "Plate reader ahead")
                .setContentText(text)
                .setSubText(ATTRIBUTION)
                .setCategory(Notification.CATEGORY_NAVIGATION)
                .setAutoCancel(true)
                .setTimeoutAfter(TIMEOUT_MS)
                .setContentIntent(openLauncher())
                .build()
        manager.notify(NOTIFICATION_ID, notification)
    }

    private fun ensureChannel() {
        val channel =
            NotificationChannel(CHANNEL_ID, "Plate-reader alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Warns when you approach a mapped licence plate reader"
            }
        manager.createNotificationChannel(channel)
    }

    private fun openLauncher(): PendingIntent? {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return null
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private companion object {
        const val CHANNEL_ID = "alpr_alerts"
        const val NOTIFICATION_ID = 25
        const val TIMEOUT_MS = 2 * 60 * 1_000L
        const val ATTRIBUTION = "Map data © OpenStreetMap contributors"
    }
}
