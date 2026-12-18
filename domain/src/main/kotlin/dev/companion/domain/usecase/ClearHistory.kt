package dev.companion.domain.usecase

import dev.companion.domain.port.ConversationRepository

/**
 * Deletes every saved conversation (PRD FR-5). With encrypted history this
 * also destroys the history key, so nothing already written can be read back
 * (ADR-0011).
 */
public class ClearHistory(private val conversations: ConversationRepository) {
    public suspend operator fun invoke() {
        conversations.clearAll()
    }
}
