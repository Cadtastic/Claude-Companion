package dev.companion.data.android.history

import dev.companion.data.history.HistoryStore
import dev.companion.data.history.StoredRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** [HistoryStore] backed by [HistoryDatabase]. */
class RoomHistoryStore(private val dao: MessageDao) : HistoryStore {
    override suspend fun insert(conversationId: String, createdAtMillis: Long, payload: ByteArray): Long = dao.insert(
        MessageEntity(id = 0, conversationId = conversationId, createdAt = createdAtMillis, payload = payload),
    )

    override suspend fun records(conversationId: String): List<StoredRecord> =
        dao.forConversation(conversationId).map { it.toRecord() }

    override fun observe(conversationId: String): Flow<List<StoredRecord>> =
        dao.observe(conversationId).map { rows -> rows.map { it.toRecord() } }

    override suspend fun trim(conversationId: String, keepLatest: Int) {
        require(keepLatest >= 0) { "keepLatest must not be negative" }
        dao.trim(conversationId, keepLatest)
    }

    override suspend fun deleteOlderThan(cutoffMillis: Long) {
        dao.deleteOlderThan(cutoffMillis)
    }

    override suspend fun clear() {
        dao.clear()
    }

    private fun MessageEntity.toRecord() = StoredRecord(id, conversationId, createdAt, payload)
}
