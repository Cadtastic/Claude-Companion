package dev.companion.data.history

import kotlinx.coroutines.flow.Flow

/**
 * One saved message as the storage layer sees it: routing metadata in the
 * clear, everything the user said or heard sealed in [payload].
 *
 * Only the conversation ID and the time are stored unencrypted, so retention
 * can run without the decryption key.
 */
public class StoredRecord(
    /** Increases with every insert; orders messages within a conversation. */
    public val id: Long,
    public val conversationId: String,
    public val createdAtMillis: Long,
    public val payload: ByteArray,
) {
    override fun equals(other: Any?): Boolean = other is StoredRecord &&
        other.id == id &&
        other.conversationId == conversationId &&
        other.createdAtMillis == createdAtMillis &&
        other.payload.contentEquals(payload)

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = "StoredRecord(id=$id, conversationId=$conversationId, ${payload.size} bytes)"
}

/**
 * Storage for [StoredRecord]s, implemented with Room in `:data-android`.
 * Kept free of Android types so the history logic is tested on the JVM (ADR-0008).
 */
public interface HistoryStore {
    /** Saves a record and returns its [StoredRecord.id]. */
    public suspend fun insert(conversationId: String, createdAtMillis: Long, payload: ByteArray): Long

    /** The conversation's records, oldest first. */
    public suspend fun records(conversationId: String): List<StoredRecord>

    /** [records], re-emitted whenever the conversation changes. */
    public fun observe(conversationId: String): Flow<List<StoredRecord>>

    /** In every conversation, deletes all but the newest [keepLatest] records. */
    public suspend fun trim(keepLatest: Int)

    /** Deletes records created before [oldestMillis] or after [newestMillis], across all conversations. */
    public suspend fun deleteOutside(oldestMillis: Long, newestMillis: Long)

    public suspend fun clear()
}
