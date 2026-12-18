package dev.companion.hardware.duet

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Notification listener for the Duet pager (F5). It only forwards to
 * [DuetListenerHub]; filtering and mapping happen in the domain
 * (`DuetNotificationFilter`). Declared in this module's manifest and enabled
 * when the user grants notification access (docs/duet-pager.md).
 */
class DuetNotificationListener : NotificationListenerService() {
    override fun onListenerConnected() {
        DuetListenerHub.onConnected(this)
    }

    override fun onListenerDisconnected() {
        DuetListenerHub.onDisconnected(this)
        // The system can unbind listeners (for example after an app update); ask to be bound again.
        requestRebind(ComponentName(this, DuetNotificationListener::class.java))
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn?.let(DuetListenerHub::onPosted)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        sbn?.let(DuetListenerHub::onRemoved)
    }
}
