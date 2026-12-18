package dev.companion.data.android.capture

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.data.android.KeystoreStringSealer
import dev.companion.data.capture.CaptureDestinationsCodec
import dev.companion.domain.model.CaptureDestinations
import dev.companion.domain.port.CaptureDestinationStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.security.GeneralSecurityException

/**
 * Webhook URL, webhook token and email address for voice capture (F9),
 * sealed together under their own Keystore key in the secrets DataStore,
 * which is excluded from backups (docs/configuration.md#secrets).
 */
class KeystoreCaptureDestinationStore(private val dataStore: DataStore<Preferences>) : CaptureDestinationStore {
    private val sealer = KeystoreStringSealer(KEY_ALIAS)

    override val destinations: Flow<CaptureDestinations> =
        dataStore.data
            .map { prefs -> prefs[DESTINATIONS]?.let(::open) ?: CaptureDestinations() }
            .flowOn(Dispatchers.IO)
            .distinctUntilChanged()

    override suspend fun save(destinations: CaptureDestinations) {
        if (destinations == CaptureDestinations()) return clear()
        val sealed = withContext(Dispatchers.IO) { sealer.seal(CaptureDestinationsCodec.encode(destinations)) }
        dataStore.edit { it[DESTINATIONS] = sealed }
    }

    override suspend fun clear() {
        dataStore.edit { it.remove(DESTINATIONS) }
    }

    /** An unreadable value (key invalidated, data damaged) reads as "nothing set"; the user enters it again. */
    private fun open(stored: String): CaptureDestinations = try {
        CaptureDestinationsCodec.decode(sealer.open(stored))
    } catch (_: GeneralSecurityException) {
        CaptureDestinations()
    } catch (_: IllegalArgumentException) {
        CaptureDestinations()
    }

    private companion object {
        const val KEY_ALIAS = "companion_capture_destinations"
        val DESTINATIONS = stringPreferencesKey("capture_destinations_encrypted")
    }
}
