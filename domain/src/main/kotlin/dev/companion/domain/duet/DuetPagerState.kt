package dev.companion.domain.duet

import dev.companion.domain.model.DuetInbox
import dev.companion.domain.model.DuetNotification
import dev.companion.domain.model.DuetResult
import dev.companion.domain.model.DuetTarget
import dev.companion.domain.model.NotificationAccess

/**
 * What the pager shows: the cards, which one has wheel focus, and which of its
 * choices PTT will trigger. Immutable; every input returns a new state.
 *
 * Focus follows the card's key, so a new notification arriving on top does not
 * move the user's selection. When the focused card disappears, focus moves to
 * the card that took its place.
 */
public data class DuetPagerState(
    val access: NotificationAccess = NotificationAccess.DISCONNECTED,
    val cards: List<DuetNotification> = emptyList(),
    val selectedKey: String? = null,
    /** Index into [choicesFor] of the selected card. */
    val choice: Int = 0,
    /** Result of the last command, shown briefly. `null` when there is nothing to report. */
    val notice: DuetResult? = null,
) {
    public val selectedIndex: Int get() = cards.indexOfFirst { it.key == selectedKey }

    public val selected: DuetNotification? get() = cards.getOrNull(selectedIndex)

    /** The choice PTT triggers on the selected card, or `null` when there is no card. */
    public val selectedTarget: DuetTarget? get() = selected?.let { choicesFor(it).getOrNull(choice) }

    public fun withInbox(inbox: DuetInbox): DuetPagerState {
        val newCards = inbox.notifications
        val kept = newCards.firstOrNull { it.key == selectedKey }
        val newSelected =
            when {
                kept != null -> selectedKey
                newCards.isEmpty() -> null
                // The focused card went away: focus the card now at its position (or the last one).
                selectedKey != null && selectedIndex >= 0 -> newCards[
                    selectedIndex.coerceAtMost(
                        newCards.lastIndex,
                    ),
                ].key
                else -> newCards.first().key
            }
        return copy(
            access = inbox.access,
            cards = newCards,
            selectedKey = newSelected,
            choice = if (kept != null) choice.coerceIn(0, choiceCount(kept) - 1) else 0,
        )
    }

    /** Wheel down: next (older) card. Stops at the end. */
    public fun next(): DuetPagerState = moveBy(1)

    /** Wheel up: previous (newer) card. Stops at the top. */
    public fun previous(): DuetPagerState = moveBy(-1)

    /** Wheel press: cycle through the selected card's choices (open, then each action). */
    public fun cycleChoice(): DuetPagerState {
        val card = selected ?: return this
        return copy(choice = (choice + 1) % choiceCount(card))
    }

    public fun select(key: String, choice: Int = 0): DuetPagerState {
        val card = cards.firstOrNull { it.key == key } ?: return this
        return copy(selectedKey = key, choice = choice.coerceIn(0, choiceCount(card) - 1))
    }

    public fun withNotice(result: DuetResult?): DuetPagerState = copy(notice = result)

    private fun moveBy(delta: Int): DuetPagerState {
        if (cards.isEmpty()) return this
        val from = selectedIndex.takeIf { it >= 0 } ?: 0
        val to = (from + delta).coerceIn(0, cards.lastIndex)
        return if (to == from && selectedKey != null) this else copy(selectedKey = cards[to].key, choice = 0)
    }

    public companion object {
        /**
         * The choices PTT can trigger on [card], in wheel-press order. "Open" comes
         * first when the card has a content intent, then each of its actions.
         * A card with neither still offers [DuetTarget.Open], which falls back to
         * opening Duet.
         */
        public fun choicesFor(card: DuetNotification): List<DuetTarget> {
            val actions = card.actions.map { DuetTarget.Action(it.index) }
            return if (card.canOpen || actions.isEmpty()) listOf(DuetTarget.Open) + actions else actions
        }

        private fun choiceCount(card: DuetNotification): Int = choicesFor(card).size
    }
}
