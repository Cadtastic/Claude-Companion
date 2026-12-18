package dev.companion.domain.duet

import dev.companion.domain.model.DuetAction
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.Integrations

/**
 * A system notification reduced to the fields the pager needs. Device adapters
 * build it from Android's `StatusBarNotification`, so the filtering rules stay
 * in pure Kotlin and are unit tested here.
 */
public data class BrowserNotification(
    val key: String,
    val packageName: String,
    val title: String?,
    val text: String?,
    /**
     * The notification's sub-text. Firefox-based browsers (IronFox included)
     * put the host of the page that posted a web notification here (Mozilla
     * android-components `NativeNotificationBridge`), and the page does not
     * control it, so it is the origin signal. Still to be confirmed on the
     * device in M1 (docs/duet-pager.md#testing-on-a-device).
     */
    val subText: String?,
    val postedAtMs: Long,
    val ongoing: Boolean = false,
    val groupSummary: Boolean = false,
    val hasContentIntent: Boolean = true,
    /** Action labels by their index in the original notification. Actions that need typed input are left out. */
    val actions: List<DuetAction> = emptyList(),
)

/**
 * Decides which browser notifications are Duet notifications (ADR-0007).
 *
 * A notification is accepted when it comes from the configured browser package,
 * is a normal alert (not ongoing, not a group summary) and its [BrowserNotification.subText]
 * is exactly the configured origin host. The title and body are never used for
 * matching, because any website can write "claude.ai" there.
 *
 * Origin forms:
 * - `claude.ai` (or a URL such as `https://claude.ai/duet`): that host only.
 * - `*.claude.ai`: that host and its subdomains.
 * - [ANY_ORIGIN]: every alert from the browser. Use it only for a browser that
 *   does not report the origin.
 *
 * Anything that normalises to an empty host matches nothing (fails closed).
 */
public class DuetNotificationFilter(integrations: Integrations) {
    private val browserPackage = integrations.duetBrowserPackage
    private val rawOrigin = integrations.duetNotificationOrigin.trim()
    private val anyOrigin = rawOrigin == ANY_ORIGIN
    private val includeSubdomains = rawOrigin.startsWith(SUBDOMAIN_PREFIX)
    private val origin: String = normalizeHost(rawOrigin.removePrefix(SUBDOMAIN_PREFIX))

    public fun accepts(notification: BrowserNotification): Boolean {
        if (notification.packageName != browserPackage) return false
        if (notification.ongoing || notification.groupSummary) return false
        if (anyOrigin) return true
        if (origin.isEmpty()) return false
        val host = notification.subText?.let(::normalizeHost).orEmpty()
        if (host.isEmpty()) return false
        return host == origin || (includeSubdomains && host.endsWith(".$origin"))
    }

    /** Maps an accepted notification to a pager card, or returns `null` when it is not a Duet notification. */
    public fun toDuetNotification(notification: BrowserNotification): DuetNotification? {
        if (!accepts(notification)) return null
        val title = notification.title?.trim().orEmpty()
        val text = notification.text?.trim().orEmpty()
        return DuetNotification(
            key = notification.key,
            title = title.ifEmpty { text.ifEmpty { DEFAULT_TITLE } },
            text = if (title.isEmpty()) "" else text,
            postedAtMs = notification.postedAtMs,
            source = notification.subText?.trim()?.takeIf { it.isNotEmpty() },
            actions = notification.actions.filter { it.label.isNotBlank() },
            canOpen = notification.hasContentIntent,
        )
    }

    /** Maps and sorts a snapshot of notifications, newest first. */
    public fun inbox(notifications: Collection<BrowserNotification>): List<DuetNotification> =
        notifications.mapNotNull(::toDuetNotification).sortedByDescending { it.postedAtMs }

    public companion object {
        /** Origin value that accepts every alert from the configured browser. */
        public const val ANY_ORIGIN: String = "*"

        /** Prefix that extends an origin to its subdomains, as in `*.claude.ai`. */
        public const val SUBDOMAIN_PREFIX: String = "*."

        internal const val DEFAULT_TITLE: String = "Duet"

        /**
         * Reduces `https://www.Claude.ai:443/duet` or `claude.ai.` to `claude.ai`, so
         * configuration and browser output compare the same way.
         */
        internal fun normalizeHost(value: String): String = value
            .trim()
            .lowercase()
            .substringAfter("://")
            .substringBefore('/')
            .substringBefore('?')
            .substringBefore('#')
            .substringAfterLast('@')
            .substringBefore(':')
            .trimEnd('.')
            .removePrefix("www.")
    }
}
