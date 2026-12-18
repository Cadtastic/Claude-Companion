package dev.companion.data.conversation

import dev.companion.domain.model.Conversation
import dev.companion.domain.model.Message
import dev.companion.domain.port.ConversationRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/**
 * Process-lifetime history, lost when the launcher process dies. Used when
 * `history.persist` is off (see [SwitchableConversationRepository]) and in tests.
 */
public class InMemoryConversationRepository : ConversationRepository {
    private val store = MutableStateFlow<Map<String, Conversation>>(emptyMap())

    override suspend fun get(id: String): Conversation? = store.value[id]

    override suspend fun append(conversationId: String, message: Message): Conversation {
        lateinit var updated: Conversation
        store.update { current ->
            updated = (current[conversationId] ?: Conversation(conversationId)).append(message)
            current + (conversationId to updated)
        }
        return updated
    }

    override fun observe(id: String): Flow<Conversation?> = store.map { it[id] }.distinctUntilChanged()

    override suspend fun clearAll() {
        store.value = emptyMap()
    }
}
