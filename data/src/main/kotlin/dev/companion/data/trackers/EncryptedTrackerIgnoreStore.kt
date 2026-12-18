package dev.companion.data.trackers

import dev.companion.data.history.HistoryCipher
import dev.companion.data.reminders.ReminderBlobStore
import dev.companion.domain.port.TrackerIgnoreStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import javax.crypto.AEADBadTagException
import kotlin.coroutines.CoroutineContext

/**
 * Tags the user ignored (F14, ADR-0026), sealed as one AES-GCM blob under
 * their own key like the guard's home (ADR-0020): a list of your own tags'
 * addresses says what you carry. A blob that can never be opened is dropped
 * (nothing is ignored then, which fails safe: you are alerted again); a
 * transient Keystore error never overwrites it.
 */
public class EncryptedTrackerIgnoreStore(
    private val store: ReminderBlobStore,
    private val cipher: HistoryCipher,
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val onError: (Exception) -> Unit = {},
) : TrackerIgnoreStore {
    private val lock = Mutex()
    private val cached = MutableStateFlow<Set<String>?>(null)

    override val ignored: Flow<Set<String>> = flow {
        try {
            lock.withLock { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keystore temporarily unusable: ignore nothing for now; the stored blob is kept for a later try.
            onError(e)
            emit(emptySet())
        }
        emitAll(cached.filterNotNull())
    }

    override suspend fun update(change: (Set<String>) -> Set<String>): Set<String> = lock.withLock {
        val next = change(load()).filter { it.isNotBlank() }.toSet()
        withContext(ioContext) {
            val plain = json.encodeToString(StoredIgnores.serializer(), StoredIgnores(next.toList()))
            store.write(cipher.seal(plain.toByteArray(Charsets.UTF_8), AAD))
        }
        cached.value = next
        next
    }

    override suspend fun clearAll() {
        lock.withLock {
            withContext(ioContext) {
                store.delete()
                cipher.destroyKey()
            }
            cached.value = emptySet()
        }
    }

    /** Call with [lock] held. Throws, caching nothing, on a failure a retry might fix. */
    private suspend fun load(): Set<String> {
        cached.value?.let { return it }
        val loaded =
            withContext(ioContext) {
                val sealed = store.read() ?: return@withContext emptySet()
                try {
                    val plain = String(cipher.open(sealed, AAD), Charsets.UTF_8)
                    json.decodeFromString(StoredIgnores.serializer(), plain).keys.filter { it.isNotBlank() }.toSet()
                } catch (e: GeneralSecurityException) {
                    if (!e.isPermanent()) throw e
                    onError(e)
                    store.delete()
                    emptySet()
                } catch (e: SerializationException) {
                    onError(e)
                    store.delete()
                    emptySet()
                }
            }
        cached.value = loaded
        return loaded
    }

    /** See EncryptedLocationReminderStore: failures no retry can fix. */
    private fun GeneralSecurityException.isPermanent(): Boolean =
        this is AEADBadTagException || this is InvalidKeyException || javaClass == GeneralSecurityException::class.java

    private companion object {
        /** Binds the ciphertext to this purpose and format version. */
        val AAD: ByteArray = "companion-tracker-ignores-v1".toByteArray(Charsets.UTF_8)

        val json = Json { ignoreUnknownKeys = true }
    }
}

@Serializable
private data class StoredIgnores(val keys: List<String> = emptyList())
