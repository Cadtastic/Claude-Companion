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

    @Query(
        """
        DELETE FROM messages
        WHERE conversation_id = :conversationId
          AND id NOT IN (
            SELECT id FROM messages WHERE conversation_id = :conversationId ORDER BY id DESC LIMIT :keepLatest
          )
        """,
    )
    suspend fun trim(conversationId: String, keepLatest: Int)

    @Query("DELETE FROM messages WHERE created_at < :cutoff")
    suspend fun deleteOlderThan(cutoff: Long)

    @Query("DELETE FROM messages")
    suspend fun clear()
}
