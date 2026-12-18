package dev.companion.hardware.motion

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.provider.Settings
import dev.companion.domain.port.NotificationSilencer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Turns system Do Not Disturb on while the device lies face-down (F4, ADR-0012).
 *
 * Needs Do Not Disturb access, which the user grants in system settings
 * ([requestAccess]). Uses the priority-only filter, so alarms and anything the
 * user allows through Do Not Disturb still ring. It only ever undoes its own
 * change, and remembers that change on disk so a restart while face-down does
 * not leave Do Not Disturb on for good.
 */
class AndroidNotificationSilencer(private val context: Context) : NotificationSilencer {
    private val notifications = context.getSystemService(NotificationManager::class.java)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override fun hasAccess(): Boolean = notifications?.isNotificationPolicyAccessGranted == true

    override fun requestAccess() {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }

    override suspend fun silence(): Boolean = withContext(Dispatchers.IO) {
        val manager = notifications ?: return@withContext false
        if (prefs.getBoolean(KEY_SILENCED, false)) return@withContext true
        if (!manager.isNotificationPolicyAccessGranted) return@withContext false
        // The user already chose a Do Not Disturb mode: leave it to them.
        if (manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL) return@withContext false
        manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        prefs.edit().putBoolean(KEY_SILENCED, true).apply()
        true
    }

    override suspend fun restore(): Unit = withContext(Dispatchers.IO) {
        if (!prefs.getBoolean(KEY_SILENCED, false)) return@withContext
        prefs.edit().putBoolean(KEY_SILENCED, false).apply()
        val manager = notifications ?: return@withContext
        // Only undo our own change: if the user picked another mode since, keep theirs.
        if (manager.isNotificationPolicyAccessGranted &&
            manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY
        ) {
            manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
        }
    }

    private companion object {
        const val PREFS = "motion_gestures"
        const val KEY_SILENCED = "dnd_set_by_companion"
    }
}
