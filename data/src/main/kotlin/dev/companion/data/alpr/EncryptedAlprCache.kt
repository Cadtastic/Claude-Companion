package dev.companion.data.alpr

import dev.companion.data.history.HistoryCipher
import dev.companion.data.reminders.ReminderBlobStore
import dev.companion.domain.model.AlprArea
import dev.companion.domain.model.AlprCamera
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.port.AlprCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.security.GeneralSecurityException
import kotlin.coroutines.CoroutineContext

/**
 * The downloaded plate-reader area (F13, ADR-0027), sealed as one AES-GCM
 * blob under its own key. The cameras are public map data, but the area's
 * centre says roughly where you have been, so it is not kept in the clear.
 * It is only a cache: anything unreadable is deleted and downloaded again.
 */
public class EncryptedAlprCache(
    private val store: ReminderBlobStore,
    private val cipher: HistoryCipher,
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val onError: (Exception) -> Unit = {},
) : AlprCache {
    private val lock = Mutex()

    override suspend fun load(): AlprArea? = lock.withLock {
        withContext(ioContext) {
            val sealed = store.read() ?: return@withContext null
            try {
                val plain = String(cipher.open(sealed, AAD), Charsets.UTF_8)
                json.decodeFromString(StoredArea.serializer(), plain).toArea()
            } catch (e: GeneralSecurityException) {
                onError(e)
                store.delete()
                null
            } catch (e: SerializationException) {
                onError(e)
                store.delete()
                null
            } catch (e: IllegalArgumentException) {
                onError(e)
                store.delete()
                null
            }
        }
    }

    override suspend fun save(area: AlprArea) {
        lock.withLock {
            withContext(ioContext) {
                val plain = json.encodeToString(StoredArea.serializer(), area.toStored())
                store.write(cipher.seal(plain.toByteArray(Charsets.UTF_8), AAD))
            }
        }
    }

    override suspend fun clear() {
        lock.withLock {
            withContext(ioContext) {
                store.delete()
                cipher.destroyKey()
            }
        }
    }

    private companion object {
        /** Binds the ciphertext to this purpose and format version. */
        val AAD: ByteArray = "companion-alpr-v1".toByteArray(Charsets.UTF_8)
        val json = Json { ignoreUnknownKeys = true }
    }
}

@Serializable
private data class StoredArea(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
    val fetchedAtMillis: Long,
    val cameras: List<StoredCamera>,
)

@Serializable
private data class StoredCamera(
    val id: String,
    val latitude: Double,
    val longitude: Double,
    val facing: List<Double> = emptyList(),
    val manufacturer: String? = null,
    val operator: String? = null,
)

private fun AlprArea.toStored() = StoredArea(
    latitude = center.latitude,
    longitude = center.longitude,
    radiusMeters = radiusMeters,
    fetchedAtMillis = fetchedAtMillis,
    cameras = cameras.map {
        StoredCamera(it.id, it.point.latitude, it.point.longitude, it.facing, it.manufacturer, it.operator)
    },
)

/** Throws IllegalArgumentException when the area itself is invalid; cameras that no longer validate are dropped. */
private fun StoredArea.toArea() = AlprArea(
    center = GeoPoint(latitude, longitude),
    radiusMeters = radiusMeters,
    fetchedAtMillis = fetchedAtMillis,
    cameras =
    cameras.mapNotNull {
        runCatching { AlprCamera(it.id, GeoPoint(it.latitude, it.longitude), it.facing, it.manufacturer, it.operator) }
            .getOrNull()
    },
)
