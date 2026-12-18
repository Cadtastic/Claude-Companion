package dev.companion.hardware.duet

import android.service.notification.StatusBarNotification
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Hand-off point between [DuetNotificationListener], which the system creates
 * and binds, and [AndroidDuetNotificationCenter], which the app's DI graph
 * owns. A process-wide object is the only link the two can share, because the
 * system instantiates the service itself.
 *
 * Only notifications the [watch]ed predicate accepts (Duet notifications) are
 * kept; everything else, from other apps or other sites, is dropped as soon as
 * it arrives. Until a predicate is set, nothing is kept.
 *
 * Every method is synchronized: listener callbacks arrive on the main thread
 * while [watch] runs on a background dispatcher, and a snapshot must not
 * overwrite a post or removal that happened while it was being read.
 */
internal object DuetListenerHub {
    private const val TAG = "DuetListener"

    private val mutableConnected = MutableStateFlow(false)
    private val mutableNotifications = MutableStateFlow<Map<String, StatusBarNotification>>(emptyMap())

    private var listener: DuetNotificationListener? = null
    private var accepts: (StatusBarNotification) -> Boolean = { false }

    val connected: StateFlow<Boolean> = mutableConnected.asStateFlow()
    val notifications: StateFlow<Map<String, StatusBarNotification>> = mutableNotifications.asStateFlow()

    /** Sets which notifications to keep and rebuilds the snapshot with it. */
    @Synchronized
    fun watch(predicate: (StatusBarNotification) -> Boolean) {
        accepts = predicate
        listener?.let(::snapshot) ?: run { mutableNotifications.value = emptyMap() }
    }

    @Synchronized
    fun onConnected(service: DuetNotificationListener) {
        listener = service
        snapshot(service)
        mutableConnected.value = true
    }

    @Synchronized
    fun onDisconnected(service: DuetNotificationListener) {
        if (listener !== service) return
        listener = null
        mutableConnected.value = false
        mutableNotifications.value = emptyMap()
    }

    @Synchronized
    fun onPosted(notification: StatusBarNotification) {
        val current = mutableNotifications.value
        mutableNotifications.value =
            if (keep(notification)) {
                current + (notification.key to notification)
            } else {
                // An update can turn a kept notification into one we must not keep (for example ongoing).
                current - notification.key
            }
    }

    @Synchronized
    fun onRemoved(notification: StatusBarNotification) {
        mutableNotifications.value = mutableNotifications.value - notification.key
    }

    @Synchronized
    fun find(key: String): StatusBarNotification? = mutableNotifications.value[key]

    /** Removes a notification from the shade. Returns false when the listener is not connected. */
    @Synchronized
    fun cancel(key: String): Boolean {
        val service = listener ?: return false
        return try {
            service.cancelNotification(key)
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Listener lost access while dismissing", e)
            false
        }
    }

    private fun snapshot(service: DuetNotificationListener) {
        val active =
            try {
                service.activeNotifications.orEmpty()
            } catch (e: SecurityException) {
                // Thrown when the listener is not (or no longer) bound.
                Log.w(TAG, "Could not read active notifications", e)
                emptyArray()
            }
        mutableNotifications.value = active.filter(::keep).associateBy { it.key }
    }

    private fun keep(notification: StatusBarNotification): Boolean = try {
        accepts(notification)
    } catch (e: RuntimeException) {
        // A malformed notification (for example bad extras) must not crash the listener.
        Log.w(TAG, "Skipping a notification that could not be read", e)
        false
    }
}
