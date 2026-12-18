package dev.companion.data.history

import dev.companion.domain.model.Conversation
import dev.companion.domain.model.HistorySettings
import dev.companion.domain.model.Message
import dev.companion.domain.port.ConversationRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * Conversation history saved on the device, each message sealed with [cipher]
 * (ADR-0010). Retention follows [settings]: messages past `retentionDays` or
 * beyond `maxMessagesPerConversation` are deleted, and turning `persist` off
 * wipes everything saved.
 *
 * Saving is best effort. If the key is unavailable a message is not saved and
 * [onError] is told, but the conversation carries on. Records that can no
 * longer be opened (key reset, tampering) are skipped and age out normally.
 */
public class EncryptedConversationRepository(
    private val store: HistoryStore,
    private val cipher: HistoryCipher,
    private val settings: Flow<HistorySettings>,
    private val clock: () -> Long = System::currentTimeMillis,
    private val cryptoDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val onError: (Throwable) -> Unit = {},
) : ConversationRepository {
    private val cache = OpenedMessageCache(CACHE_SIZE)

    override suspend fun get(id: String): Conversation? {
        val policy = settings.first()
        return toConversation(id, store.records(id), policy)
    }

    override suspend fun append(conversationId: String, message: Message): Conversation {
        val policy = settings.first()
        if (!policy.persist) {
            // Callers route around this repository when persist is off; never write in that state.
            return Conversation(conversationId, listOf(message))
        }
        val now = clock()
        val sealed =
            withContext(cryptoDispatcher) {
                try {
                    cipher.seal(MessageCodec.encode(message, policy.storeImages), associatedData(conversationId, now))
                } catch (e: GeneralSecurityException) {
                    onError(e)
                    null
                }
            }
        val saved = sealed?.let { store.insert(conversationId, now, it) }
        store.trim(conversationId, policy.maxMessagesPerConversation)
        store.deleteOlderThan(cutoff(policy, now))
        val conversation = get(conversationId) ?: Conversation(conversationId)
        // Unsaved (key unavailable): still hand the caller the turn it just added.
        return if (saved == null) conversation.append(message) else conversation
    }

    override fun observe(id: String): Flow<Conversation?> = combine(store.observe(id), settings) { records, policy ->
        toConversation(id, records, policy)
    }.distinctUntilChanged()

    /** Deletes every message, then destroys the key so leftovers on flash cannot be read. */
    override suspend fun clearAll() {
        store.clear()
        cache.clear()
        withContext(cryptoDispatcher) {
            try {
                cipher.destroyKey()
            } catch (e: GeneralSecurityException) {
                onError(e)
            }
        }
    }

    /** Applies the current retention policy once. */
    public suspend fun prune() {
        val policy = settings.first()
        if (policy.persist) store.deleteOlderThan(cutoff(policy, clock())) else clearAll()
    }

    /**
     * Prunes now, whenever the policy changes, and every [interval] after that.
     * The launcher runs for weeks, so expiry cannot wait for the next message. Never returns.
     */
    public suspend fun enforceRetention(interval: Duration = 1.hours) {
        settings.distinctUntilChanged().collectLatest {
            while (true) {
                prune()
                delay(interval)
            }
        }
    }

    private suspend fun toConversation(
        id: String,
        records: List<StoredRecord>,
        policy: HistorySettings,
    ): Conversation? {
        if (!policy.persist) return null
        val cutoff = cutoff(policy, clock())
        val messages =
            withContext(cryptoDispatcher) {
                records.filter { it.createdAtMillis >= cutoff }.mapNotNull(::open)
            }
        return if (messages.isEmpty()) null else Conversation(id, messages)
    }

    private fun open(record: StoredRecord): Message? = cache.getOrPut(record.id) {
        try {
            MessageCodec.decode(
                cipher.open(record.payload, associatedData(record.conversationId, record.createdAtMillis)),
            )
        } catch (e: GeneralSecurityException) {
            onError(e)
            null
        } catch (e: IllegalArgumentException) {
            onError(e)
            null
        }
    }

    private fun cutoff(policy: HistorySettings, now: Long): Long = now - policy.retentionDays.days.inWholeMilliseconds

    internal companion object {
        /** Opened messages kept in memory, so observing a conversation does not decrypt it all again. */
        const val CACHE_SIZE: Int = 256

        /** Binds a payload to its row: a payload copied to another conversation or time fails to open. */
        fun associatedData(conversationId: String, createdAtMillis: Long): ByteArray =
            "companion-history/v1/$conversationId/$createdAtMillis".toByteArray(Charsets.UTF_8)
    }
}

/**
 * Small LRU of opened messages by record ID. Records never change once written,
 * so an entry never goes stale. A `null` result (unreadable record) is cached too,
 * so a bad record is reported once rather than on every emission.
 */
private class OpenedMessageCache(private val capacity: Int) {
    private val entries =
        object : LinkedHashMap<Long, Message?>(capacity, LOAD_FACTOR, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Message?>?): Boolean = size > capacity
        }

    @Synchronized
    fun getOrPut(id: Long, open: () -> Message?): Message? {
        if (entries.containsKey(id)) return entries[id]
        return open().also { entries[id] = it }
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private companion object {
        const val LOAD_FACTOR = 0.75f
    }
}
