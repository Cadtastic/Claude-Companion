package dev.companion.domain.duet

import dev.companion.domain.model.DuetInbox
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.DuetResult
import dev.companion.domain.model.DuetTarget
import dev.companion.domain.model.NotificationAccess

/** The card and choice PTT would trigger. Both are `null` when there is no card. */
public data class DuetSelection(val key: String?, val target: DuetTarget?)

/**
 * What the pager shows: the cards, which one has wheel focus, and which of its
 * choices PTT will trigger. Immutable; every input returns a new state.
 *
 * Focus follows the card's key, so a new notification arriving on top does not
 * move the user's selection. When the focused card disappears, or its choices
 * change under the user, focus moves but [stale] is set: the next PTT only
 * reports that the request changed, so it never approves something the user
 * did not look at. Any user navigation clears [stale].
 */
public data class DuetPagerState(
    val access: NotificationAccess = NotificationAccess.DISCONNECTED,
    val cards: List<DuetNotification> = emptyList(),
    val selectedKey: String? = null,
    /** Index into [choicesFor] of the selected card. */
    val choice: Int = 0,
    /** Result of the last command, shown briefly. `null` when there is nothing to report. */
    val notice: DuetResult? = null,
    /** Focus or choices changed without user input since the user last navigated. */
    val stale: Boolean = false,
) {
    public val selectedIndex: Int get() = cards.indexOfFirst { it.key == selectedKey }

    public val selected: DuetNotification? get() = cards.getOrNull(selectedIndex)

    /** The choice PTT triggers on the selected card, or `null` when there is no card. */
    public val selectedTarget: DuetTarget? get() = selected?.let { choicesFor(it).getOrNull(choice) }

    public val selection: DuetSelection get() = DuetSelection(selected?.key, selectedTarget)

    public fun withInbox(inbox: DuetInbox): DuetPagerState {
        val newCards = inbox.notifications
        val previous = selected
        val kept = newCards.firstOrNull { it.key == selectedKey }
        val newSelected =
            when {
                kept != null -> kept.key
                newCards.isEmpty() -> null
                // The focused card went away: focus the card now at its position (or the last one).
                previous != null -> newCards[selectedIndex.coerceAtMost(newCards.lastIndex)].key
                else -> newCards.first().key
            }
        val focusMoved = previous != null && kept == null && newSelected != null
        val choicesChanged = previous != null && kept != null && choicesFor(kept) != choicesFor(previous)
        return copy(
            access = inbox.access,
            cards = newCards,
            selectedKey = newSelected,
            choice = if (kept != null && !choicesChanged) choice else 0,
            stale = stale || focusMoved || choicesChanged,
        )
    }

    /** Wheel down: next (older) card. Stops at the end. */
    public fun next(): DuetPagerState = moveBy(1)

    /** Wheel up: previous (newer) card. Stops at the top. */
    public fun previous(): DuetPagerState = moveBy(-1)

    /** Wheel press: cycle through the selected card's choices (open, then each action). */
    public fun cycleChoice(): DuetPagerState {
        val card = selected ?: return copy(stale = false)
        return copy(choice = (choice + 1) % choicesFor(card).size, stale = false)
    }

    public fun select(key: String, choice: Int = 0): DuetPagerState {
        val card = cards.firstOrNull { it.key == key } ?: return this
        return copy(selectedKey = key, choice = choice.coerceIn(0, choicesFor(card).lastIndex), stale = false)
    }

    public fun withNotice(result: DuetResult?): DuetPagerState = copy(notice = result)

    /** Marks the current focus as seen, after the user was told it changed. */
    public fun acknowledged(): DuetPagerState = copy(stale = false)

    private fun moveBy(delta: Int): DuetPagerState {
        if (cards.isEmpty()) return copy(stale = false)
        val from = selectedIndex.takeIf { it >= 0 } ?: 0
        val to = (from + delta).coerceIn(0, cards.lastIndex)
        val moved = to != from || selectedKey == null
        return copy(selectedKey = cards[to].key, choice = if (moved) 0 else choice, stale = false)
    }

    public companion object {
        /**
         * The choices PTT can trigger on [card], in wheel-press order. [DuetTarget.Open]
         * always comes first, so the default choice never approves or denies
         * anything; it falls back to opening Duet when the card has no content
         * intent. Then come the card's actions.
         */
        public fun choicesFor(card: DuetNotification): List<DuetTarget> =
            listOf(DuetTarget.Open) + card.actions.map { DuetTarget.Action(it.index) }
    }
}
