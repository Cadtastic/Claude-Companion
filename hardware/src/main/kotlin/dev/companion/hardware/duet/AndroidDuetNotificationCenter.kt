package dev.companion.hardware.duet

import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import dev.companion.domain.duet.DuetNotificationFilter
import dev.companion.domain.model.DuetInbox
import dev.companion.domain.model.DuetResult
import dev.companion.domain.model.DuetTarget
import dev.companion.domain.model.NotificationAccess
import dev.companion.domain.port.DuetNotificationCenter
import dev.companion.domain.port.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * [DuetNotificationCenter] on Android's notification listener (F5, ADR-0007).
 *
 * The inbox is rebuilt from [DuetListenerHub] whenever a notification, the
 * settings or the access state change. Before any intent fires, the live
 * notification is checked against the filter again, so a stale card can never
 * trigger another app's intent.
 */
class AndroidDuetNotificationCenter(context: Context, settings: SettingsRepository, scope: CoroutineScope) :
    DuetNotificationCenter {
    private val appContext = context.applicationContext
    private val component = ComponentName(appContext, DuetNotificationListener::class.java)
    private val accessChecks = MutableStateFlow(0)

    private val filter: StateFlow<DuetNotificationFilter?> =
        settings.settings
            .map { it.integrations }
            .distinctUntilChanged()
            .map { DuetNotificationFilter(it) }
            // Keep only Duet notifications in memory; other apps' and sites' are dropped on arrival.
            .onEach { filter -> DuetListenerHub.watch { filter.accepts(it.toBrowserNotification()) } }
            .stateIn(scope, SharingStarted.Eagerly, null)

    override val inbox: Flow<DuetInbox> =
        combine(DuetListenerHub.connected, DuetListenerHub.notifications, filter, accessChecks) {
                connected,
                active,
                currentFilter,
                _,
            ->
            val access =
                when {
                    connected -> NotificationAccess.GRANTED
                    isAccessGranted() -> NotificationAccess.DISCONNECTED
                    else -> NotificationAccess.NOT_GRANTED
                }
            val cards =
                if (connected && currentFilter != null) {
                    currentFilter.inbox(active.values.map { it.toBrowserNotification() })
                } else {
                    emptyList()
                }
            DuetInbox(access, cards)
        }.distinctUntilChanged()
            .flowOn(Dispatchers.Default)

    override suspend fun perform(key: String, target: DuetTarget): DuetResult {
        if (!DuetListenerHub.connected.value) return DuetResult.NO_ACCESS
        val currentFilter = filter.value ?: return DuetResult.FAILED
        val live = DuetListenerHub.find(key) ?: return DuetResult.GONE
        if (!currentFilter.accepts(live.toBrowserNotification())) return DuetResult.GONE
        val intent = live.intentFor(target) ?: return DuetResult.NOT_ACTIONABLE
        return try {
            intent.send(appContext, 0, null, null, null, null, pendingIntentSendOptions())
            DuetResult.DONE
        } catch (e: PendingIntent.CanceledException) {
            Log.i(TAG, "Duet notification intent was cancelled", e)
            DuetResult.GONE
        }
    }

    override suspend fun dismiss(key: String): DuetResult = when {
        DuetListenerHub.find(key) == null -> DuetResult.GONE
        DuetListenerHub.cancel(key) -> DuetResult.DONE
        else -> DuetResult.NO_ACCESS
    }

    override suspend fun requestAccess(): DuetResult {
        val detail =
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, component.flattenToString())
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        // GSIs may strip the per-app detail screen; fall back to the list of listeners.
        for (intent in listOf(detail, list)) {
            try {
                appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return DuetResult.DONE
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No settings screen for ${intent.action}", e)
            }
        }
        return DuetResult.FAILED
    }

    override fun refresh() {
        accessChecks.update { it + 1 }
        if (!DuetListenerHub.connected.value && isAccessGranted()) {
            NotificationListenerService.requestRebind(component)
        }
    }

    private fun isAccessGranted(): Boolean =
        appContext.getSystemService(NotificationManager::class.java)?.isNotificationListenerAccessGranted(component) ==
            true

    private companion object {
        const val TAG = "DuetPager"
    }
}

/**
 * Lets the notification's intent open the browser while the launcher is on
 * screen. Since Android 14 the sender of a `PendingIntent` must opt in to share
 * its right to start activities; without it the browser may not come forward.
 * Android 14 and 15 only offer the broader "allowed" mode, which Android 16
 * deprecates in favour of "allow if visible".
 */
@Suppress("DEPRECATION")
internal fun pendingIntentSendOptions(): Bundle? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return null
    val mode =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        } else {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
    return ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(mode).toBundle()
}
