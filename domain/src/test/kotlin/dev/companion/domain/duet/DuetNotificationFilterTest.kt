package dev.companion.domain.duet

import dev.companion.domain.fake.testSettings
import dev.companion.domain.model.DuetAction
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DuetNotificationFilterTest {
    // testSettings(): browser com.example.browser, origin duet.example.
    private val integrations = testSettings().integrations
    private val filter = DuetNotificationFilter(integrations)

    private fun notification(
        key: String = "k",
        packageName: String = "com.example.browser",
        title: String? = "Approve purchase?",
        text: String? = "Duet wants to buy a ticket",
        subText: String? = "duet.example",
        postedAtMs: Long = 1_000,
        ongoing: Boolean = false,
        groupSummary: Boolean = false,
        hasContentIntent: Boolean = true,
        actions: List<DuetAction> = emptyList(),
    ) = BrowserNotification(
        key = key,
        packageName = packageName,
        title = title,
        text = text,
        subText = subText,
        postedAtMs = postedAtMs,
        ongoing = ongoing,
        groupSummary = groupSummary,
        hasContentIntent = hasContentIntent,
        actions = actions,
    )

    @Test
    fun `accepts a web notification from the duet origin`() {
        assertTrue(filter.accepts(notification()))
    }

    @Test
    fun `accepts normalised hosts but not subdomains by default`() {
        assertTrue(filter.accepts(notification(subText = "WWW.Duet.Example.")))
        assertFalse(filter.accepts(notification(subText = "app.duet.example")))
    }

    @Test
    fun `a star prefix opts into subdomains`() {
        val sub = DuetNotificationFilter(integrations.copy(duetNotificationOrigin = "*.duet.example"))
        assertTrue(sub.accepts(notification(subText = "app.duet.example")))
        assertTrue(sub.accepts(notification(subText = "duet.example")))
        assertFalse(sub.accepts(notification(subText = "evilduet.example")))
    }

    @Test
    fun `an origin that normalises to nothing fails closed`() {
        for (origin in listOf("https://", "www.", ":443", "*.")) {
            val empty = DuetNotificationFilter(integrations.copy(duetNotificationOrigin = origin))
            assertFalse(empty.accepts(notification(subText = "")), origin)
            assertFalse(empty.accepts(notification(subText = " ")), origin)
            assertFalse(empty.accepts(notification()), origin)
        }
    }

    @Test
    fun `a blank sub-text never matches`() {
        assertFalse(filter.accepts(notification(subText = "  ")))
    }

    @Test
    fun `rejects other packages, other sites and look-alike hosts`() {
        assertFalse(filter.accepts(notification(packageName = "com.other.browser")))
        assertFalse(filter.accepts(notification(subText = "example.com")))
        assertFalse(filter.accepts(notification(subText = "duet.example.evil.test")))
        assertFalse(filter.accepts(notification(subText = "evilduet.example")))
        assertFalse(filter.accepts(notification(subText = null)))
    }

    @Test
    fun `never trusts the title or body for the origin`() {
        assertFalse(filter.accepts(notification(title = "duet.example", text = "duet.example", subText = "evil.test")))
    }

    @Test
    fun `rejects ongoing notifications and group summaries`() {
        assertFalse(filter.accepts(notification(ongoing = true)))
        assertFalse(filter.accepts(notification(groupSummary = true)))
    }

    @Test
    fun `configured origin may be a full url`() {
        val urlFilter =
            DuetNotificationFilter(integrations.copy(duetNotificationOrigin = "https://www.duet.example:443/duet"))
        assertTrue(urlFilter.accepts(notification()))
    }

    @Test
    fun `wildcard origin accepts every alert from the browser only`() {
        val any = DuetNotificationFilter(integrations.copy(duetNotificationOrigin = DuetNotificationFilter.ANY_ORIGIN))
        assertTrue(any.accepts(notification(subText = null)))
        assertFalse(any.accepts(notification(packageName = "com.other.browser")))
        assertFalse(any.accepts(notification(ongoing = true)))
    }

    @Test
    fun `maps to a card with actions and source`() {
        val card =
            filter.toDuetNotification(
                notification(actions = listOf(DuetAction(0, "Approve"), DuetAction(1, " "), DuetAction(2, "Deny"))),
            )!!
        assertEquals("Approve purchase?", card.title)
        assertEquals("Duet wants to buy a ticket", card.text)
        assertEquals("duet.example", card.source)
        assertEquals(listOf(DuetAction(0, "Approve"), DuetAction(2, "Deny")), card.actions)
        assertTrue(card.canOpen)
    }

    @Test
    fun `a card without a title uses its text, then a default`() {
        val bodyOnly = filter.toDuetNotification(notification(title = " ", text = "Body"))!!
        assertEquals("Body", bodyOnly.title)
        assertEquals("", bodyOnly.text)
        val empty = filter.toDuetNotification(notification(title = null, text = null))!!
        assertEquals(DuetNotificationFilter.DEFAULT_TITLE, empty.title)
    }

    @Test
    fun `rejected notifications map to null`() {
        assertNull(filter.toDuetNotification(notification(subText = "evil.test")))
    }

    @Test
    fun `inbox keeps duet notifications newest first`() {
        val inbox =
            filter.inbox(
                listOf(
                    notification(key = "old", postedAtMs = 1),
                    notification(key = "other", subText = "evil.test", postedAtMs = 3),
                    notification(key = "new", postedAtMs = 2),
                ),
            )
        assertEquals(listOf("new", "old"), inbox.map { it.key })
    }
}
