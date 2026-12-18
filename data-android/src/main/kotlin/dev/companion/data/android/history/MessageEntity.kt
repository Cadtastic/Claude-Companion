package dev.companion.data.android.history

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One saved message. Only routing metadata is in the clear; [payload] is
 * AES-GCM ciphertext (ADR-0011). Changing this class changes the schema:
 * bump [HistoryDatabase.VERSION] and add a migration.
 */
@Entity(
    tableName = "messages",
    indices = [Index(value = ["conversation_id", "id"]), Index(value = ["created_at"])],
)
class MessageEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long,
    @ColumnInfo(name = "conversation_id")
    val conversationId: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "payload")
    val payload: ByteArray,
)
