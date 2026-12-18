package dev.companion.domain.model

/**
 * A Duet notification shown as a pager card (F5, ADR-0007).
 *
 * Browser notifications carry little structure, so [text] may be empty and
 * [actions] may be missing. [canOpen] is false when the notification has no
 * content intent, in which case the pager opens Duet instead.
 */
public data class DuetNotification(
    /** Stable system key of the notification; used to act on or dismiss it. */
    val key: String,
    val title: String,
    val text: String,
    val postedAtMs: Long,
    /** Site that posted it, as the browser reported it (for example `claude.ai`). */
    val source: String? = null,
    /** Buttons the page attached, such as "Approve" or "Deny". */
    val actions: List<DuetAction> = emptyList(),
    val canOpen: Boolean = true,
)

/**
 * One button on a [DuetNotification]. [index] is the button's position in the
 * original notification, so adapters can find it again.
 */
public data class DuetAction(val index: Int, val label: String) {
    init {
        require(index >= 0) { "index must not be negative" }
    }
}

/** Whether the launcher may read notifications (Android notification listener access). */
public enum class NotificationAccess {
    /** Access granted and the listener is connected. */
    GRANTED,

    /** Access granted but the system has not (re)connected the listener yet. */
    DISCONNECTED,

    /** The user has not granted notification access. */
    NOT_GRANTED,
}

/** Current Duet notifications, newest first, plus whether the launcher can see them at all. */
public data class DuetInbox(val access: NotificationAccess, val notifications: List<DuetNotification> = emptyList()) {
    public companion object {
        public val Unknown: DuetInbox = DuetInbox(NotificationAccess.DISCONNECTED)
    }
}

/** What to trigger on a [DuetNotification]. */
public sealed interface DuetTarget {
    /** The notification's own content intent, like tapping it in the shade. */
    public data object Open : DuetTarget

    /** One of the notification's [DuetAction]s, by [DuetAction.index]. */
    public data class Action(val index: Int) : DuetTarget
}

/** Outcome of a Duet command. Failures are expected on real devices and are shown, never thrown. */
public enum class DuetResult {
    DONE,

    /** The notification was removed or its intent was cancelled before it could fire. */
    GONE,

    /** The notification has nothing to trigger for that target. */
    NOT_ACTIONABLE,

    /** The configured browser is not installed (docs/configuration.md#integrations). */
    BROWSER_MISSING,

    /** Notification access is missing, so the command could not run. */
    NO_ACCESS,

    /** Any other platform failure; details go to the log. */
    FAILED,
}
