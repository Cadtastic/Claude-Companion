package dev.companion.domain.port

import dev.companion.domain.model.CompanionSettings
import dev.companion.domain.model.Conversation
import dev.companion.domain.model.Message
import kotlinx.coroutines.flow.Flow

/** Conversation history and memory. */
public interface ConversationRepository {
    /** The conversation, or `null` when it has no messages. */
    public suspend fun get(id: String): Conversation?

    public suspend fun append(conversationId: String, message: Message): Conversation

    public fun observe(id: String): Flow<Conversation?>

    /** Deletes every conversation (PRD FR-5: history can be cleared). */
    public suspend fun clearAll()
}

/** The resolved, layered configuration (docs/configuration.md#layers). */
public interface SettingsRepository {
    public val settings: Flow<CompanionSettings>
}

/** Device-local secret storage. Values never leave the device. */
public interface SecretStore : ApiKeyStatus {
    public suspend fun apiKey(): String?

    public suspend fun setApiKey(value: String)

    /** Uses the launcher without a key: removes any stored key and remembers the choice (ADR-0030). */
    public suspend fun skipApiKey()

    /** Forgets the key and any choice to go without one, so first-run setup asks again. */
    public suspend fun clearApiKey()
}
