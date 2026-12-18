package dev.companion.data.android.history

import android.content.Context
import dev.companion.data.history.AesGcmHistoryCipher
import dev.companion.data.history.EncryptedConversationRepository
import dev.companion.domain.model.HistorySettings
import kotlinx.coroutines.flow.Flow

/** Builds the on-device, encrypted conversation history (ADR-0011). */
object HistoryStorage {
    fun create(
        context: Context,
        settings: Flow<HistorySettings>,
        onError: (Throwable) -> Unit,
    ): EncryptedConversationRepository = EncryptedConversationRepository(
        store = RoomHistoryStore(HistoryDatabase.open(context).messages()),
        cipher = AesGcmHistoryCipher(KeystoreHistoryKeySource()),
        settings = settings,
        onError = onError,
    )
}
