package dev.companion.data.history

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** Test double with the same contract as the Room store. */
class InMemoryHistoryStore : HistoryStore {
    private val rows = MutableStateFlow<List<StoredRecord>>(emptyList())
    private var nextId = 1L

    val all: List<StoredRecord> get() = rows.value

    override suspend fun insert(conversationId: String, createdAtMillis: Long, payload: ByteArray): Long {
        failure?.let { throw it }
        val id = nextId++
        rows.update { it + StoredRecord(id, conversationId, createdAtMillis, payload) }
        return id
    }

    /** Overwrites a row, to simulate tampering. */
    fun replace(record: StoredRecord) {
        rows.update { current -> current.map { if (it.id == record.id) record else it } }
    }

    override suspend fun records(conversationId: String): List<StoredRecord> {
        failure?.let { throw it }
        return rows.value.filter { it.conversationId == conversationId }
    }

    override fun observe(conversationId: String): Flow<List<StoredRecord>> =
        rows.map { all -> all.filter { it.conversationId == conversationId } }.distinctUntilChanged()

    /** When set, every call fails, to simulate a broken database. */
    var failure: Exception? = null

    override suspend fun trim(keepLatest: Int) {
        failure?.let { throw it }
        val keep = rows.value.groupBy {
            it.conversationId
        }.values.flatMap { it.takeLast(keepLatest) }.map { it.id }.toSet()
        rows.update { all -> all.filter { it.id in keep } }
    }

    override suspend fun deleteOutside(oldestMillis: Long, newestMillis: Long) {
        failure?.let { throw it }
        rows.update { all -> all.filter { it.createdAtMillis in oldestMillis..newestMillis } }
    }

    override suspend fun clear() {
        rows.value = emptyList()
    }
}
