package dev.companion.data.reminders

import dev.companion.data.history.HistoryCipher
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.LocationReminder
import dev.companion.domain.model.Place
import dev.companion.domain.model.Presence
import dev.companion.domain.model.ReminderTrigger
import dev.companion.domain.port.LocationReminderStore
import dev.companion.domain.reminders.ReminderBook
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

/** Where the sealed reminder book is kept. Blocking; called on an IO context. */
public interface ReminderBlobStore {
    /** The stored bytes, or null when nothing is stored. */
    @Throws(IOException::class)
    public fun read(): ByteArray?

    /** Replaces the stored bytes atomically. */
    @Throws(IOException::class)
    public fun write(bytes: ByteArray)

    public fun delete()
}

/**
 * Saved places, reminders and presence (F11, ADR-0017), sealed as one AES-GCM
 * blob under their own key. Coordinates are personal, so they are never
 * written in the clear. The book is small (a few dozen places), so it is
 * rewritten whole on each change. A blob that can never be opened (key gone,
 * data altered) is dropped; a transient Keystore error never overwrites it.
 */
public class EncryptedLocationReminderStore(
    private val store: ReminderBlobStore,
    private val cipher: HistoryCipher,
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val onError: (Exception) -> Unit = {},
) : LocationReminderStore {
    private val lock = Mutex()
    private val state = MutableStateFlow<ReminderBook?>(null)

    override val book: Flow<ReminderBook> = flow {
        try {
            lock.withLock { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keystore temporarily unusable: show an empty book now; the stored blob is kept for a later try.
            onError(e)
            emit(ReminderBook())
        }
        emitAll(state.filterNotNull())
    }

    override suspend fun update(change: (ReminderBook) -> ReminderBook): ReminderBook = lock.withLock {
        val next = change(load())
        withContext(ioContext) {
            val plain = json.encodeToString(StoredBook.serializer(), next.toStored())
            store.write(cipher.seal(plain.toByteArray(Charsets.UTF_8), AAD))
        }
        state.value = next
        next
    }

    override suspend fun clearAll() {
        lock.withLock {
            withContext(ioContext) {
                store.delete()
                cipher.destroyKey()
            }
            state.value = ReminderBook()
        }
    }

    /** Call with [lock] held. Throws, caching nothing, on a failure a retry might fix. */
    private suspend fun load(): ReminderBook {
        state.value?.let { return it }
        val loaded =
            withContext(ioContext) {
                val sealed = store.read() ?: return@withContext ReminderBook()
                try {
                    val plain = String(cipher.open(sealed, AAD), Charsets.UTF_8)
                    json.decodeFromString(StoredBook.serializer(), plain).toBook()
                } catch (e: GeneralSecurityException) {
                    if (!e.isPermanent()) throw e
                    onError(e)
                    store.delete()
                    ReminderBook()
                } catch (e: SerializationException) {
                    onError(e)
                    store.delete()
                    ReminderBook()
                }
            }
        state.value = loaded
        return loaded
    }

    /** See EncryptedCaptureInbox: failures no retry can fix. */
    private fun GeneralSecurityException.isPermanent(): Boolean =
        this is AEADBadTagException || this is InvalidKeyException || javaClass == GeneralSecurityException::class.java

    private companion object {
        /** Binds the ciphertext to this purpose and format version. */
        val AAD: ByteArray = "companion-location-reminders-v1".toByteArray(Charsets.UTF_8)

        val json = Json { ignoreUnknownKeys = true }
    }
}

@Serializable
private data class StoredBook(
    val places: List<StoredPlace> = emptyList(),
    val reminders: List<StoredReminder> = emptyList(),
    val presence: Map<String, String> = emptyMap(),
)

@Serializable
private data class StoredPlace(
    val id: String,
    val name: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
    val transient: Boolean = false,
)

@Serializable
private data class StoredReminder(
    val id: String,
    val placeId: String,
    val text: String,
    val trigger: String,
    val createdAtMillis: Long,
)

private fun ReminderBook.toStored() = StoredBook(
    places = places.map {
        StoredPlace(it.id, it.name, it.center.latitude, it.center.longitude, it.radiusMeters, it.transient)
    },
    reminders = reminders.map { StoredReminder(it.id, it.placeId, it.text, it.trigger.name, it.createdAtMillis) },
    presence = presence.mapValues { it.value.name },
)

/** Records that no longer validate are skipped rather than losing the whole book. */
private fun StoredBook.toBook(): ReminderBook {
    val names = mutableSetOf<String>()
    val keptPlaces =
        places.mapNotNull { stored ->
            runCatching {
                Place(
                    stored.id,
                    stored.name,
                    GeoPoint(stored.latitude, stored.longitude),
                    stored.radiusMeters,
                    stored.transient,
                )
            }.getOrNull()?.takeIf { names.add(ReminderBook.nameKey(it.name)) }
        }.distinctBy { it.id }
    val placeIds = keptPlaces.map { it.id }.toSet()
    val keptReminders =
        reminders.mapNotNull { stored ->
            val trigger = ReminderTrigger.entries.firstOrNull { it.name == stored.trigger } ?: return@mapNotNull null
            runCatching { LocationReminder(stored.id, stored.placeId, stored.text, trigger, stored.createdAtMillis) }
                .getOrNull()
                ?.takeIf { it.placeId in placeIds }
        }.distinctBy { it.id }
    val keptPresence =
        presence.mapNotNull { (id, value) ->
            Presence.entries.firstOrNull { it.name == value }?.let { id to it }
        }.toMap()
    // A transient place whose reminder record was dropped has nothing left to do.
    val referenced = keptReminders.map { it.placeId }.toSet()
    return ReminderBook(keptPlaces.filter { !it.transient || it.id in referenced }, keptReminders)
        .withPresence(keptPresence)
}
