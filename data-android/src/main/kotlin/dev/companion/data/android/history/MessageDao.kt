package dev.companion.data.android.history

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface MessageDao {
    @Insert
    suspend fun insert(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE conversation_id = :conversationId ORDER BY id")
    suspend fun forConversation(conversationId: String): List<MessageEntity>

    @Query("SELECT * FROM messages WHERE conversation_id = :conversationId ORDER BY id")
    fun observe(conversationId: String): Flow<List<MessageEntity>>

    /** Keeps the newest [keepLatest] rows of every conversation (window functions need SQLite 3.25, API 30+). */
    @Query(
        """
        DELETE FROM messages WHERE id IN (
          SELECT id FROM (
            SELECT id, ROW_NUMBER() OVER (PARTITION BY conversation_id ORDER BY id DESC) AS newest_first
            FROM messages
          ) WHERE newest_first > :keepLatest
        )
        """,
    )
    suspend fun trim(keepLatest: Int)

    @Query("DELETE FROM messages WHERE created_at < :oldest OR created_at > :newest")
    suspend fun deleteOutside(oldest: Long, newest: Long)

    @Query("DELETE FROM messages")
    suspend fun clear()
}
