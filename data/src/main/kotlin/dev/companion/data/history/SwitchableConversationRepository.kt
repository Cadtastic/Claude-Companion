package dev.companion.data.history

import dev.companion.domain.model.Conversation
import dev.companion.domain.model.Message
import dev.companion.domain.port.ConversationRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest

/**
 * Sends each call to [saved] while `history.persist` is on and to [volatile]
 * while it is off, so turning saving off takes effect at once without a restart.
 */
public class SwitchableConversationRepository(
    private val saved: ConversationRepository,
    private val volatile: ConversationRepository,
    private val persist: Flow<Boolean>,
) : ConversationRepository {
    override suspend fun get(id: String): Conversation? = current().get(id)

    override suspend fun append(conversationId: String, message: Message): Conversation =
        current().append(conversationId, message)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observe(id: String): Flow<Conversation?> =
        persist.distinctUntilChanged().flatMapLatest { on -> (if (on) saved else volatile).observe(id) }

    override suspend fun clearAll() {
        saved.clearAll()
        volatile.clearAll()
    }

    private suspend fun current(): ConversationRepository = if (persist.first()) saved else volatile
}
