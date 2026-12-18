package dev.companion.domain.duet

import dev.companion.domain.model.DuetAction
import dev.companion.domain.model.DuetInbox
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.DuetTarget
import dev.companion.domain.model.NotificationAccess
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DuetPagerStateTest {
    private fun card(key: String, actions: Int = 0, canOpen: Boolean = true) = DuetNotification(
        key = key,
        title = key,
        text = "",
        postedAtMs = 0,
        actions = List(actions) { DuetAction(it, "Action $it") },
        canOpen = canOpen,
    )

    private fun inbox(vararg cards: DuetNotification) = DuetInbox(NotificationAccess.GRANTED, cards.toList())

    @Test
    fun `first inbox focuses the newest card`() {
        val state = DuetPagerState().withInbox(inbox(card("a"), card("b")))
        assertEquals("a", state.selectedKey)
        assertEquals(NotificationAccess.GRANTED, state.access)
        assertEquals(DuetTarget.Open, state.selectedTarget)
    }

    @Test
    fun `focus follows the card when a new one arrives on top`() {
        val state = DuetPagerState().withInbox(inbox(card("a"), card("b"))).next()
        assertEquals("b", state.selectedKey)
        assertEquals("b", state.withInbox(inbox(card("new"), card("a"), card("b"))).selectedKey)
    }

    @Test
    fun `focus moves to the card in the same place when the focused one goes`() {
        val state = DuetPagerState().withInbox(inbox(card("a"), card("b"), card("c"))).next()
        assertEquals("c", state.withInbox(inbox(card("a"), card("c"))).selectedKey)
        val last = DuetPagerState().withInbox(inbox(card("a"), card("b"))).next()
        assertEquals("a", last.withInbox(inbox(card("a"))).selectedKey)
        assertNull(last.withInbox(inbox()).selectedKey)
    }

    @Test
    fun `wheel stops at both ends`() {
        val state = DuetPagerState().withInbox(inbox(card("a"), card("b")))
        assertEquals("a", state.previous().selectedKey)
        assertEquals("b", state.next().next().next().selectedKey)
    }

    @Test
    fun `wheel press cycles open then each action and wraps`() {
        val state = DuetPagerState().withInbox(inbox(card("a", actions = 2)))
        assertEquals(DuetTarget.Open, state.selectedTarget)
        assertEquals(DuetTarget.Action(0), state.cycleChoice().selectedTarget)
        assertEquals(DuetTarget.Action(1), state.cycleChoice().cycleChoice().selectedTarget)
        assertEquals(DuetTarget.Open, state.cycleChoice().cycleChoice().cycleChoice().selectedTarget)
    }

    @Test
    fun `moving to another card resets the choice`() {
        val state = DuetPagerState().withInbox(inbox(card("a", actions = 1), card("b", actions = 1))).cycleChoice()
        assertEquals(DuetTarget.Open, state.next().selectedTarget)
    }

    @Test
    fun `open is always the first and default choice`() {
        val choices = DuetPagerState.choicesFor(card("a", actions = 2, canOpen = false))
        assertEquals(listOf(DuetTarget.Open, DuetTarget.Action(0), DuetTarget.Action(1)), choices)
    }

    @Test
    fun `a card with nothing to trigger still offers open`() {
        assertEquals(listOf(DuetTarget.Open), DuetPagerState.choicesFor(card("a", canOpen = false)))
    }

    @Test
    fun `changed choices reset the choice and mark the focus stale`() {
        val state = DuetPagerState().withInbox(inbox(card("a", actions = 2))).cycleChoice().cycleChoice()
        val changed = state.withInbox(inbox(card("a", actions = 1)))
        assertEquals(DuetTarget.Open, changed.selectedTarget)
        assertTrue(changed.stale)
    }

    @Test
    fun `focus moved by the inbox is stale until the user navigates`() {
        val state = DuetPagerState().withInbox(inbox(card("a"), card("b")))
        assertFalse(state.stale)
        val moved = state.withInbox(inbox(card("b")))
        assertTrue(moved.stale)
        assertFalse(moved.next().stale)
        assertFalse(moved.cycleChoice().stale)
        assertFalse(moved.acknowledged().stale)
    }

    @Test
    fun `unchanged or new cards on top do not mark the focus stale`() {
        val state = DuetPagerState().withInbox(inbox(card("a", actions = 1))).cycleChoice()
        val again = state.withInbox(inbox(card("new"), card("a", actions = 1)))
        assertFalse(again.stale)
        assertEquals(DuetTarget.Action(0), again.selectedTarget)
    }

    @Test
    fun `select focuses a card by key and ignores unknown keys`() {
        val state = DuetPagerState().withInbox(inbox(card("a"), card("b", actions = 1)))
        assertEquals(DuetTarget.Action(0), state.select("b", choice = 1).selectedTarget)
        assertEquals("a", state.select("missing").selectedKey)
    }
}
