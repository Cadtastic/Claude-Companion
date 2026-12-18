package dev.companion.data.network

import dev.companion.data.capture.CaptureBlobStore
import dev.companion.data.capture.StoredCapture
import dev.companion.data.capture.toCapture
import dev.companion.data.capture.toStored
import dev.companion.data.history.HistoryCipher
import dev.companion.data.history.MessageCodec
import dev.companion.domain.model.OutboxEntry
import dev.companion.domain.model.OutboxPayload
import dev.companion.domain.model.QuestionOrigin
import dev.companion.domain.model.SinkType
import dev.companion.domain.port.Outbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
 * The offline queue (F7, ADR-0018), sealed as one AES-GCM blob with its own
 * key, the same way as the capture list (ADR-0013). Questions keep their
 * photos, since a Look question means nothing without one; the queue is
 * small (`outbox.maxItems`, `outbox.maxPhotos`) and every entry leaves it as
 * soon as it is sent, dropped or expired.
 *
 * If the key is gone (for example after a device reset) the unreadable blob
 * is dropped and the queue starts empty; a transient Keystore error never
 * overwrites it.
 */
public class EncryptedOutbox(
    private val store: CaptureBlobStore,
    private val cipher: HistoryCipher,
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val onError: (Exception) -> Unit = {},
    private val loadRetryMs: Long = DEFAULT_LOAD_RETRY_MS,
) : Outbox {
    private val lock = Mutex()
    private val state = MutableStateFlow<List<OutboxEntry>?>(null)

    override val entries: Flow<List<OutboxEntry>> = flow {
        var reported = false
        while (true) {
            try {
                lock.withLock { load() }
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Keystore temporarily unusable: show an empty queue now and keep trying, so entries
                // stored before a restart are still sent once the key is usable. The blob is never overwritten.
                onError(e)
                if (!reported) emit(emptyList())
                reported = true
                delay(loadRetryMs)
            }
        }
        emitAll(state.filterNotNull())
    }

    override suspend fun add(entry: OutboxEntry) {
        change { list -> list.filterNot { it.id == entry.id } + entry }
    }

    override suspend fun update(entry: OutboxEntry) {
        change { list -> list.map { if (it.id == entry.id) entry else it } }
    }

    override suspend fun remove(id: String) {
        change { list -> list.filterNot { it.id == id } }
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

    private suspend fun change(transform: (List<OutboxEntry>) -> List<OutboxEntry>) {
        lock.withLock {
            val current = load()
            val next = transform(current)
            if (next == current) return
            withContext(ioContext) {
                if (next.isEmpty()) {
                    // Nothing waiting: leave no ciphertext of sent questions behind.
                    store.delete()
                } else {
                    val plain = json.encodeToString(StoredOutbox.serializer(), StoredOutbox(next.map { it.toStored() }))
                    store.write(cipher.seal(plain.toByteArray(Charsets.UTF_8), AAD))
                }
            }
            state.value = next
        }
    }

    /**
     * Call with [lock] held. A blob that can never be opened (key gone, data
     * altered) is dropped; any other failure is thrown and nothing is cached,
     * so a change never overwrites entries it could not read.
     */
    private suspend fun load(): List<OutboxEntry> {
        state.value?.let { return it }
        val loaded =
            withContext(ioContext) {
                val sealed = store.read() ?: return@withContext emptyList()
                try {
                    val plain = String(cipher.open(sealed, AAD), Charsets.UTF_8)
                    json.decodeFromString(StoredOutbox.serializer(), plain).entries.mapNotNull { it.toEntry() }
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

    /** See EncryptedCaptureInbox: failures that no retry can fix. */
    private fun GeneralSecurityException.isPermanent(): Boolean =
        this is AEADBadTagException || this is InvalidKeyException || javaClass == GeneralSecurityException::class.java

    public companion object {
        /** Wait between attempts to open a blob the Keystore could not open yet. */
        public const val DEFAULT_LOAD_RETRY_MS: Long = 30_000

        /** Binds the ciphertext to this purpose and format version. */
        private val AAD: ByteArray = "companion-outbox-v1".toByteArray(Charsets.UTF_8)

        private val json = Json { ignoreUnknownKeys = true }
    }
}

@Serializable
private data class StoredOutbox(val entries: List<StoredEntry>)

@Serializable
private data class StoredEntry(
    val id: String,
    val createdAtMillis: Long,
    val attempts: Int = 0,
    val question: StoredQuestion? = null,
    val capture: StoredCaptureRetry? = null,
)

@Serializable
private data class StoredQuestion(
    val conversationId: String,
    /** [MessageCodec] JSON, images included. */
    val message: String,
    val modeId: String? = null,
    val origin: String,
)

@Serializable
private data class StoredCaptureRetry(
    val capture: StoredCapture,
    val sinks: List<String>,
    val reorganize: Boolean,
    val keptLocally: Boolean,
)

private fun OutboxEntry.toStored(): StoredEntry = when (val payload = payload) {
    is OutboxPayload.Question ->
        StoredEntry(
            id = id,
            createdAtMillis = createdAtMillis,
            attempts = attempts,
            question =
            StoredQuestion(
                conversationId = payload.conversationId,
                message = String(MessageCodec.encode(payload.message, storeImages = true), Charsets.UTF_8),
                modeId = payload.modeId,
                origin = payload.origin.name,
            ),
        )
    is OutboxPayload.CaptureRetry ->
        StoredEntry(
            id = id,
            createdAtMillis = createdAtMillis,
            attempts = attempts,
            capture =
            StoredCaptureRetry(
                capture = payload.capture.toStored(),
                sinks = payload.sinks.map { it.name },
                reorganize = payload.reorganize,
                keptLocally = payload.keptLocally,
            ),
        )
}

/** An entry that no longer validates (or comes from a newer format) is skipped rather than breaking the queue. */
private fun StoredEntry.toEntry(): OutboxEntry? = try {
    val payload =
        when {
            question != null ->
                OutboxPayload.Question(
                    conversationId = question.conversationId,
                    message = MessageCodec.decode(question.message.toByteArray(Charsets.UTF_8)),
                    modeId = question.modeId,
                    origin = QuestionOrigin.valueOf(question.origin),
                )
            capture != null ->
                OutboxPayload.CaptureRetry(
                    capture = capture.capture.toCapture() ?: return null,
                    sinks = capture.sinks.map(SinkType::valueOf),
                    reorganize = capture.reorganize,
                    keptLocally = capture.keptLocally,
                )
            else -> return null
        }
    OutboxEntry(id, createdAtMillis, payload, attempts)
} catch (_: IllegalArgumentException) {
    null
}
