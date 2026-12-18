package dev.companion.data.panic

import dev.companion.data.history.HistoryCipher
import dev.companion.domain.model.ActiveAlert
import dev.companion.domain.model.ContactKind
import dev.companion.domain.model.PanicContact
import dev.companion.domain.model.PanicEvent
import dev.companion.domain.model.PanicSetup
import dev.companion.domain.model.PinHash
import dev.companion.domain.port.PanicStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.InvalidKeyException
import java.util.Base64
import javax.crypto.AEADBadTagException
import kotlin.coroutines.CoroutineContext

/** Where the sealed panic blob is kept. Blocking; called on an IO context. */
public interface PanicBlobStore {
    /** The stored bytes, or null when nothing is stored. */
    @Throws(IOException::class)
    public fun read(): ByteArray?

    /** Replaces the stored bytes atomically. */
    @Throws(IOException::class)
    public fun write(bytes: ByteArray)

    public fun delete()
}

/**
 * Panic contacts, PIN hashes, the message and the alert in progress (F17,
 * ADR-0023), sealed as one AES-GCM blob under their own Keystore key. Its own
 * key means a duress wipe of the rest of the launcher's data never stops an
 * alert. The blob is a few kilobytes, so it is rewritten whole on each
 * change. A blob that can never be opened (key gone, data altered) is
 * dropped; a transient Keystore error never overwrites it.
 */
public class EncryptedPanicStore(
    private val store: PanicBlobStore,
    private val cipher: HistoryCipher,
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val onError: (Exception) -> Unit = {},
) : PanicStore {
    private val lock = Mutex()
    private val state = MutableStateFlow<Contents?>(null)

    override val setup: Flow<PanicSetup> = flow {
        try {
            lock.withLock { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keystore temporarily unusable: nothing set up for now; the stored blob is kept for a later try.
            onError(e)
            emit(PanicSetup())
        }
        emitAll(state.filterNotNull().map { it.setup })
    }

    override suspend fun saveSetup(setup: PanicSetup) {
        lock.withLock { write(load().copy(setup = setup)) }
    }

    override suspend fun activeAlert(): ActiveAlert? = lock.withLock { load().alert }

    override suspend fun saveActiveAlert(alert: ActiveAlert?) {
        lock.withLock { write(load().copy(alert = alert)) }
    }

    override suspend fun clearAll() {
        lock.withLock {
            withContext(ioContext) {
                store.delete()
                cipher.destroyKey()
            }
            state.value = Contents()
        }
    }

    /** Call with [lock] held. */
    private suspend fun write(next: Contents) {
        withContext(ioContext) {
            val plain = json.encodeToString(Stored.serializer(), next.toStored())
            store.write(cipher.seal(plain.toByteArray(Charsets.UTF_8), AAD))
        }
        state.value = next
    }

    /** Call with [lock] held. Throws, caching nothing, on a failure a retry might fix. */
    private suspend fun load(): Contents {
        state.value?.let { return it }
        val loaded =
            withContext(ioContext) {
                val sealed = store.read() ?: return@withContext Contents()
                try {
                    val plain = String(cipher.open(sealed, AAD), Charsets.UTF_8)
                    json.decodeFromString(Stored.serializer(), plain).toContents()
                } catch (e: GeneralSecurityException) {
                    if (!e.isPermanent()) throw e
                    onError(e)
                    store.delete()
                    Contents()
                } catch (e: SerializationException) {
                    onError(e)
                    store.delete()
                    Contents()
                }
            }
        state.value = loaded
        return loaded
    }

    /** See EncryptedCaptureInbox: failures no retry can fix. */
    private fun GeneralSecurityException.isPermanent(): Boolean =
        this is AEADBadTagException || this is InvalidKeyException || javaClass == GeneralSecurityException::class.java

    private data class Contents(val setup: PanicSetup = PanicSetup(), val alert: ActiveAlert? = null)

    private companion object {
        /** Binds the ciphertext to this purpose and format version. */
        val AAD: ByteArray = "companion-panic-v1".toByteArray(Charsets.UTF_8)

        val json = Json { ignoreUnknownKeys = true }

        fun Contents.toStored() = Stored(
            contacts = setup.contacts.map { StoredContact(it.id, it.label, it.kind.name, it.url, it.token) },
            message = setup.message,
            safePin = setup.safePin?.toStored(),
            duressPin = setup.duressPin?.toStored(),
            wipeOnDuress = setup.wipeOnDuress,
            alert =
            alert?.let {
                StoredAlert(
                    it.id,
                    it.startedAtMillis,
                    it.sequence,
                    it.duress,
                    it.lastUpdateAtMillis,
                    it.alertDelivered,
                    it.duressDelivered,
                    it.pendingFinal?.name,
                )
            },
        )

        /** Records that no longer validate are skipped rather than losing everything. */
        fun Stored.toContents(): Contents {
            val contacts =
                contacts.mapNotNull { c ->
                    val kind = ContactKind.entries.firstOrNull { it.name == c.kind } ?: return@mapNotNull null
                    runCatching { PanicContact(c.id, c.label, kind, c.url, c.token) }.getOrNull()
                }.distinctBy { it.id }
            val safe = safePin?.toPinHash()
            val duress = duressPin?.toPinHash()?.takeIf { safe != null }
            val setup =
                runCatching { PanicSetup(contacts, message, safe, duress, wipeOnDuress && duress != null) }
                    .getOrElse { PanicSetup(contacts, safePin = safe, duressPin = duress) }
            val active = alert?.let { it.toAlert() }
            return Contents(setup, active)
        }

        fun PinHash.toStored() = StoredPin(b64(salt), b64(hash), iterations)

        fun StoredPin.toPinHash(): PinHash? = runCatching {
            PinHash(Base64.getDecoder().decode(salt), Base64.getDecoder().decode(hash), iterations)
        }.getOrNull()

        fun b64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

        fun StoredAlert.toAlert() = ActiveAlert(
            id = id,
            startedAtMillis = startedAtMillis,
            sequence = sequence,
            duress = duress,
            lastUpdateAtMillis = lastUpdateAtMillis,
            alertDelivered = alertDelivered,
            duressDelivered = duressDelivered,
            pendingFinal = PanicEvent.entries.firstOrNull { it.name == pendingFinal },
        )
    }
}

@Serializable
private data class Stored(
    val contacts: List<StoredContact> = emptyList(),
    val message: String = "",
    val safePin: StoredPin? = null,
    val duressPin: StoredPin? = null,
    val wipeOnDuress: Boolean = false,
    val alert: StoredAlert? = null,
)

@Serializable
private data class StoredContact(
    val id: String,
    val label: String,
    val kind: String,
    val url: String,
    val token: String? = null,
)

@Serializable
private data class StoredPin(val salt: String, val hash: String, val iterations: Int)

@Serializable
private data class StoredAlert(
    val id: String,
    val startedAtMillis: Long,
    val sequence: Int,
    val duress: Boolean,
    val lastUpdateAtMillis: Long,
    val alertDelivered: Boolean = false,
    val duressDelivered: Boolean = false,
    val pendingFinal: String? = null,
)
