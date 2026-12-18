package dev.companion.hardware.duet

import android.app.Notification
import android.app.PendingIntent
import android.service.notification.StatusBarNotification
import dev.companion.domain.duet.BrowserNotification
import dev.companion.domain.model.DuetAction
import dev.companion.domain.model.DuetTarget

/** Reduces a system notification to the fields the domain filter needs. */
internal fun StatusBarNotification.toBrowserNotification(): BrowserNotification {
    val extras = notification.extras
    return BrowserNotification(
        key = key,
        packageName = packageName,
        title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        // Firefox-based browsers put the full body in BigTextStyle; prefer it over the one-line text.
        text =
        (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString(),
        subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString(),
        postedAtMs = postTime,
        ongoing = isOngoing,
        groupSummary = notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
        hasContentIntent = notification.contentIntent != null,
        actions =
        notification.actions.orEmpty().withIndex().mapNotNull { (index, action) ->
            if (action.isTriggerable()) DuetAction(index, action.title?.toString().orEmpty()) else null
        },
    )
}

/** The intent behind [target], or `null` when the notification has nothing to fire for it. */
internal fun StatusBarNotification.intentFor(target: DuetTarget): PendingIntent? = when (target) {
    DuetTarget.Open -> notification.contentIntent
    is DuetTarget.Action -> notification.actions?.getOrNull(target.index)?.takeIf { it.isTriggerable() }?.actionIntent
}

// Actions that need typed input (inline reply) cannot be answered from the wheel, so they are left out.
private fun Notification.Action.isTriggerable(): Boolean = actionIntent != null && remoteInputs.isNullOrEmpty()
