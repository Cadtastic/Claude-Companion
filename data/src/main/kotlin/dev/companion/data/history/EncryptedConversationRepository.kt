package dev.companion.data.history

import dev.companion.domain.model.Conversation
import dev.companion.domain.model.HistorySettings
import dev.companion.domain.model.Message
import dev.companion.domain.port.ConversationRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

/**
 * Conversation history saved on the device, each message sealed with [cipher]
 * (ADR-0011). Retention follows [settings]: messages past `retentionDays` or
 * beyond `maxMessagesPerConversation` are deleted, and turning `persist` off
 * wipes everything saved.
 *
 * History is best effort and never breaks a conversation. If the key or the
 * database fails, the message is not saved, [onError] is told, and the caller
 * carries on. Records that can no longer be opened (key reset, tampering) are
 * skipped and age out normally. [onError] never receives message content.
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

    // Serialises writes, so a save can never land after a wipe it raced with.
    private val writeLock = Mutex()
    private var lastStamp = Long.MIN_VALUE

    override suspend fun get(id: String): Conversation? {
        val policy = settings.first()
        val records = guarded { store.records(id) } ?: return null
        return toConversation(id, records, policy)
    }

    override suspend fun append(conversationId: String, message: Message): Conversation {
        val saved =
            writeLock.withLock {
                // Read inside the lock: a wipe for persist=false may have just run.
                val policy = settings.first()
                if (!policy.persist) return@withLock false
                val stamp = nextStamp()
                val sealed =
                    withContext(cryptoDispatcher) {
                        guarded {
                            cipher.seal(
                                MessageCodec.encode(message, policy.storeImages),
                                associatedData(conversationId, stamp),
                            )
                        }
                    }
                val inserted = sealed != null && guarded { store.insert(conversationId, stamp, sealed) } != null
                applyRetention(policy, stamp)
                inserted
            }
        val conversation = get(conversationId) ?: Conversation(conversationId)
        // Not saved: still hand the caller the turn it just added.
        return if (saved) conversation else conversation.append(message)
    }

    override fun observe(id: String): Flow<Conversation?> = combine(store.observe(id), settings) { records, policy ->
        toConversation(id, records, policy)
    }.catch { e ->
        if (e is CancellationException) throw e
        onError(e)
        emit(null)
    }.distinctUntilChanged()

    /** Deletes every message, then destroys the key so leftovers on flash cannot be read. */
    override suspend fun clearAll() {
        writeLock.withLock { wipe() }
    }

    /** Applies the current retention policy once. */
    public suspend fun prune() {
        writeLock.withLock {
            val policy = settings.first()
            if (policy.persist) {
                applyRetention(policy, clock())
                // Opened copies of deleted rows must not outlive them in memory for long.
                cache.clear()
            } else {
                wipe()
            }
        }
    }

    /**
     * Prunes now, whenever the policy changes, and every [interval] after that.
     * The launcher runs for weeks, so expiry cannot wait for the next message.
     * A failed run is reported and retried next time. Never returns.
     */
    public suspend fun enforceRetention(interval: Duration = 1.hours) {
        settings.distinctUntilChanged().collectLatest {
            while (true) {
                guarded { prune() }
                delay(interval)
            }
        }
    }

    private suspend fun applyRetention(policy: HistorySettings, now: Long) {
        guarded {
            store.trim(policy.maxMessagesPerConversation)
            store.deleteOutside(oldestMillis = oldest(policy, now), newestMillis = newest(now))
        }
    }

    private suspend fun wipe() {
        guarded { store.clear() }
        cache.clear()
        withContext(cryptoDispatcher) { guarded { cipher.destroyKey() } }
    }

    private suspend fun toConversation(
        id: String,
        records: List<StoredRecord>,
        policy: HistorySettings,
    ): Conversation? {
        if (!policy.persist) return null
        val now = clock()
        val oldest = oldest(policy, now)
        val newest = newest(now)
        val messages =
            withContext(cryptoDispatcher) {
                records.filter { it.createdAtMillis in oldest..newest }.mapNotNull(::open)
            }
        return if (messages.isEmpty()) null else Conversation(id, messages)
    }

    private fun open(record: StoredRecord): Message? = cache.getOrPut(record.id) {
        guardedBlocking {
            MessageCodec.decode(
                cipher.open(record.payload, associatedData(record.conversationId, record.createdAtMillis)),
            )
        }
    }

    /** Strictly increasing per process, so two turns saved in the same millisecond still get distinct AAD. */
    private fun nextStamp(): Long = maxOf(clock(), lastStamp + 1).also { lastStamp = it }

    private fun oldest(policy: HistorySettings, now: Long): Long = now - policy.retentionDays.days.inWholeMilliseconds

    /** Rows stamped while the clock ran ahead would otherwise never expire. */
    private fun newest(now: Long): Long = now + CLOCK_SKEW.inWholeMilliseconds

    private suspend fun <T> guarded(block: suspend () -> T): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        onError(e)
        null
    }

    private fun <T> guardedBlocking(block: () -> T): T? = try {
        block()
    } catch (e: Exception) {
        onError(e)
        null
    }

    internal companion object {
        /** Opened messages kept in memory, so observing a conversation does not decrypt it all again. */
        const val CACHE_SIZE: Int = 256

        /** How far ahead of the current time a saved message may be before it counts as clock skew. */
        val CLOCK_SKEW: Duration = 1.days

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
