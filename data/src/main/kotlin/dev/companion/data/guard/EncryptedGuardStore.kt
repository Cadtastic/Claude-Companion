package dev.companion.data.guard

import dev.companion.data.history.HistoryCipher
import dev.companion.data.reminders.ReminderBlobStore
import dev.companion.domain.model.BluetoothDeviceRef
import dev.companion.domain.model.GeoPoint
import dev.companion.domain.model.GuardHome
import dev.companion.domain.model.GuardMode
import dev.companion.domain.model.GuardSettings
import dev.companion.domain.model.GuardState
import dev.companion.domain.port.GuardStore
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
 * The guard's switch position and home rules (F12, ADR-0020), sealed as one
 * AES-GCM blob under their own key, the same way as saved places
 * (ADR-0017): home coordinates, Wi-Fi names and Bluetooth addresses are
 * personal. A blob that can never be opened is dropped (the guard is then
 * off with no home); a transient Keystore error never overwrites it.
 */
public class EncryptedGuardStore(
    private val store: ReminderBlobStore,
    private val cipher: HistoryCipher,
    private val ioContext: CoroutineContext = Dispatchers.IO,
    private val onError: (Exception) -> Unit = {},
) : GuardStore {
    private val lock = Mutex()
    private val cached = MutableStateFlow<GuardState?>(null)

    override val state: Flow<GuardState> = flow {
        try {
            lock.withLock { load() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Keystore temporarily unusable: show the guard off for now; the stored blob is kept for a later try.
            onError(e)
            emit(GuardState())
        }
        emitAll(cached.filterNotNull())
    }

    override suspend fun update(change: (GuardState) -> GuardState): GuardState = lock.withLock {
        val next = change(load())
        withContext(ioContext) {
            val plain = json.encodeToString(StoredGuard.serializer(), next.toStored())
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
            cached.value = GuardState()
        }
    }

    /** Call with [lock] held. Throws, caching nothing, on a failure a retry might fix. */
    private suspend fun load(): GuardState {
        cached.value?.let { return it }
        val loaded =
            withContext(ioContext) {
                val sealed = store.read() ?: return@withContext GuardState()
                try {
                    val plain = String(cipher.open(sealed, AAD), Charsets.UTF_8)
                    json.decodeFromString(StoredGuard.serializer(), plain).toState()
                } catch (e: GeneralSecurityException) {
                    if (!e.isPermanent()) throw e
                    onError(e)
                    store.delete()
                    GuardState()
                } catch (e: SerializationException) {
                    onError(e)
                    store.delete()
                    GuardState()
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
        val AAD: ByteArray = "companion-guard-v1".toByteArray(Charsets.UTF_8)

        val json = Json { ignoreUnknownKeys = true }
    }
}

@Serializable
private data class StoredGuard(
    val mode: String = GuardMode.OFF.name,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Int = GuardSettings.DEFAULT_HOME_RADIUS_METERS,
    val wifiSsids: List<String> = emptyList(),
    val bluetooth: List<StoredDevice> = emptyList(),
)

@Serializable
private data class StoredDevice(val address: String, val name: String)

private fun GuardState.toStored() = StoredGuard(
    mode = mode.name,
    latitude = home.place?.latitude,
    longitude = home.place?.longitude,
    radiusMeters = home.radiusMeters,
    wifiSsids = home.wifiSsids.toList(),
    bluetooth = home.bluetoothDevices.map { StoredDevice(it.address, it.name) },
)

/** Rules that no longer validate are dropped one by one rather than losing the whole home. */
private fun StoredGuard.toState(): GuardState {
    val lat = latitude
    val lon = longitude
    val place = if (lat != null && lon != null) runCatching { GeoPoint(lat, lon) }.getOrNull() else null
    val radius =
        radiusMeters.takeIf { it in GuardSettings.HOME_RADIUS_RANGE } ?: GuardSettings.DEFAULT_HOME_RADIUS_METERS
    val devices = bluetooth.mapNotNull { runCatching { BluetoothDeviceRef(it.address, it.name) }.getOrNull() }.toSet()
    return GuardState(
        mode = GuardMode.entries.firstOrNull { it.name == mode } ?: GuardMode.OFF,
        home = GuardHome(place, radius, wifiSsids.filter { it.isNotBlank() }.toSet(), devices),
    )
}
