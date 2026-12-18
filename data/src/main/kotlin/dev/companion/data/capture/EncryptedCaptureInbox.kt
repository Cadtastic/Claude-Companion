package dev.companion.data.capture

import dev.companion.data.history.HistoryCipher
import dev.companion.domain.model.Capture
import dev.companion.domain.model.CaptureItem
import dev.companion.domain.model.CaptureKind
import dev.companion.domain.port.CaptureInbox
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
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import javax.crypto.AEADBadTagException
import kotlin.coroutines.CoroutineContext

/** Where the sealed capture list is kept. Blocking; called on an IO context. */
public interface CaptureBlobStore {
    /** The stored bytes, or null when nothing is stored. */
    @Throws(IOException::class)
    public fun read(): ByteArray?

    /** Replaces the stored bytes atomically. */
    @Throws(IOException::class)
    public fun write(bytes: ByteArray)

    public fun delete()
}

/**
 * The local capture list (F9), sealed as one AES-GCM blob with its own key
 * (ADR-0013). The list is small (a few hundred short items at most), so it is
 * rewritten whole on each change. If the key is gone (for example after a
 * device reset) the unreadable blob is dropped and the list starts empty.
 */
public class EncryptedCaptureInbox(
    private val store: CaptureBlobStore,
    private val cipher: HistoryCipher,
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val onError: (Exception) -> Unit = {},
) : CaptureInbox {
    private val lock = Mutex()
    private val state = MutableStateFlow<List<Capture>?>(null)

    override val captures: Flow<List<Capture>> = flow {
        try {
            lock.withLock { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keystore temporarily unusable: show an empty list now; the stored blob is kept for a later try.
            onError(e)
            emit(emptyList())
        }
        emitAll(state.filterNotNull())
    }

    override suspend fun add(capture: Capture, maxCaptures: Int) {
        require(maxCaptures > 0) { "maxCaptures must be positive" }
        update { list -> (listOf(capture) + list.filterNot { it.id == capture.id }).take(maxCaptures) }
    }

    override suspend fun remove(id: String) {
        update { list -> list.filterNot { it.id == id } }
    }

    override suspend fun clearAll() {
        lock.withLock {
            withContext(ioContext) {
                store.delete()
                cipher.destroyKey()
            }
            state.value = emptyList()
        }
    }

    private suspend fun update(change: (List<Capture>) -> List<Capture>) {
        lock.withLock {
            val next = change(load())
            withContext(ioContext) {
                val plain = json.encodeToString(StoredInbox.serializer(), StoredInbox(next.map { it.toStored() }))
                store.write(cipher.seal(plain.toByteArray(Charsets.UTF_8), AAD))
            }
            state.value = next
        }
    }

    /**
     * Call with [lock] held. A blob that can never be opened (key gone, data
     * altered) is dropped; any other failure is thrown and nothing is cached,
     * so an update never overwrites captures it could not read.
     */
    private suspend fun load(): List<Capture> {
        state.value?.let { return it }
        val loaded =
            withContext(ioContext) {
                val sealed = store.read() ?: return@withContext emptyList()
                try {
                    val plain = String(cipher.open(sealed, AAD), Charsets.UTF_8)
                    json.decodeFromString(StoredInbox.serializer(), plain).captures.mapNotNull { it.toCapture() }
                } catch (e: GeneralSecurityException) {
                    if (!e.isPermanent()) throw e
                    onError(e)
                    store.delete()
                    emptyList()
                } catch (e: SerializationException) {
                    onError(e)
                    store.delete()
                    emptyList()
                }
            }
        state.value = loaded
        return loaded
    }

    /**
     * Failures that no retry can fix: the data was altered or sealed with a
     * key that no longer exists (a new key fails the tag check), the key was
     * invalidated (Android's KeyPermanentlyInvalidatedException is an
     * InvalidKeyException), or the payload format is unknown. Anything else,
     * such as a busy Keystore, may pass.
     */
    private fun GeneralSecurityException.isPermanent(): Boolean =
        this is AEADBadTagException || this is InvalidKeyException || javaClass == GeneralSecurityException::class.java

    private companion object {
        /** Binds the ciphertext to this purpose and format version. */
        val AAD: ByteArray = "companion-capture-inbox-v1".toByteArray(Charsets.UTF_8)

        val json = Json { ignoreUnknownKeys = true }
    }
}

@Serializable
private data class StoredInbox(val captures: List<StoredCapture>)

@Serializable
internal data class StoredCapture(
    val id: String,
    val createdAtMillis: Long,
    val transcript: String,
    val structured: Boolean,
    val items: List<StoredItem>,
)

@Serializable
internal data class StoredItem(
    val kind: String,
    val title: String,
    val details: String = "",
    val due: String? = null,
    val tags: List<String> = emptyList(),
)

internal fun Capture.toStored(): StoredCapture = StoredCapture(
    id = id,
    createdAtMillis = createdAtMillis,
    transcript = transcript,
    structured = structured,
    items = items.map { StoredItem(it.kind.name, it.title, it.details, it.due, it.tags) },
)

/** A record that no longer validates is skipped rather than breaking the whole list. */
internal fun StoredCapture.toCapture(): Capture? = try {
    Capture(
        id = id,
        createdAtMillis = createdAtMillis,
        transcript = transcript,
        structured = structured,
        items =
        items.map {
            val kind = CaptureKind.entries.firstOrNull { k -> k.name == it.kind } ?: CaptureKind.NOTE
            CaptureItem(kind, it.title, it.details, it.due, it.tags)
        },
    )
} catch (_: IllegalArgumentException) {
    null
}
