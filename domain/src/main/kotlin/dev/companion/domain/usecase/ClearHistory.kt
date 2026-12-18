package dev.companion.domain.usecase

import dev.companion.domain.port.ConversationRepository
import dev.companion.domain.port.Outbox

/**
 * Deletes every saved conversation (PRD FR-5). With encrypted history this
 * also destroys the history key, so nothing already written can be read back
 * (ADR-0011). Questions and photos waiting in the offline queue are part of
 * the conversation too, so they go as well, and [onCleared] lets the queue
 * forget answers not shown yet (ADR-0018).
 */
public class ClearHistory(
    private val conversations: ConversationRepository,
    private val outbox: Outbox? = null,
    private val onCleared: () -> Unit = {},
) {
    public suspend operator fun invoke() {
        // Queue first, so a drain in progress has nothing left to add to the new, empty history.
        outbox?.clearAll()
        conversations.clearAll()
        onCleared()
    }
}
