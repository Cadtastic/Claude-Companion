package dev.companion.hardware.duet

import android.service.notification.StatusBarNotification
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Hand-off point between [DuetNotificationListener], which the system creates
 * and binds, and [AndroidDuetNotificationCenter], which the app's DI graph
 * owns. A process-wide object is the only link the two can share, because the
 * system instantiates the service itself.
 *
 * Only notifications from the [watch]ed browser package are kept, so other
 * apps' notifications are dropped as soon as they arrive.
 */
internal object DuetListenerHub {
    private const val TAG = "DuetListener"

    private val mutableConnected = MutableStateFlow(false)
    private val mutableNotifications = MutableStateFlow<Map<String, StatusBarNotification>>(emptyMap())

    @Volatile
    private var listener: DuetNotificationListener? = null

    @Volatile
    private var watchedPackage: String? = null

    val connected: StateFlow<Boolean> = mutableConnected.asStateFlow()
    val notifications: StateFlow<Map<String, StatusBarNotification>> = mutableNotifications.asStateFlow()

    /** Sets the browser package to keep notifications from and reloads the snapshot if it changed. */
    fun watch(packageName: String) {
        if (watchedPackage == packageName) return
        watchedPackage = packageName
        listener?.let(::snapshot)
    }

    fun onConnected(service: DuetNotificationListener) {
        listener = service
        snapshot(service)
        mutableConnected.value = true
    }

    fun onDisconnected(service: DuetNotificationListener) {
        if (listener !== service) return
        listener = null
        mutableConnected.value = false
        mutableNotifications.value = emptyMap()
    }

    fun onPosted(notification: StatusBarNotification) {
        if (notification.packageName != watchedPackage) return
        mutableNotifications.update { it + (notification.key to notification) }
    }

    fun onRemoved(notification: StatusBarNotification) {
        mutableNotifications.update { it - notification.key }
    }

    fun find(key: String): StatusBarNotification? = mutableNotifications.value[key]

    /** Removes a notification from the shade. Returns false when the listener is not connected. */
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
        val pkg = watchedPackage
        val active =
            try {
                service.activeNotifications.orEmpty()
            } catch (e: SecurityException) {
                // Thrown when the listener is not (or no longer) bound.
                Log.w(TAG, "Could not read active notifications", e)
                emptyArray()
            }
        mutableNotifications.value = active.filter { it.packageName == pkg }.associateBy { it.key }
    }
}
