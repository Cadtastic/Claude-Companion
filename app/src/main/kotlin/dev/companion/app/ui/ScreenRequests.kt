package dev.companion.app.ui

import android.content.Intent
import dev.companion.hardware.trackers.NotificationTrackerAlerts
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull

/**
 * Screens asked for from outside the UI, such as a notification tap. The
 * activity posts the launch intent; the UI shows the screen once and
 * consumes the request, so a configuration change does not reopen it.
 */
object ScreenRequests {
    const val TRACKERS: String = NotificationTrackerAlerts.OPEN_TRACKERS

    private val pending = MutableStateFlow<String?>(null)

    val requests: Flow<String> = pending.filterNotNull()

    fun post(intent: Intent?) {
        val request = intent?.getStringExtra(NotificationTrackerAlerts.EXTRA_OPEN) ?: return
        if (request == TRACKERS) pending.value = request
        // Handled once: a recreated activity sees the same intent again.
        intent.removeExtra(NotificationTrackerAlerts.EXTRA_OPEN)
    }

    fun consume() {
        pending.value = null
    }
}
