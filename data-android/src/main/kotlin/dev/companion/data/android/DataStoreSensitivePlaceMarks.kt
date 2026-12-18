package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringSetPreferencesKey
import dev.companion.domain.port.SensitivePlaceMarks
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Which saved places are sensitive (F16, ADR-0022). Only random place IDs
 * are stored here; names and coordinates stay in the encrypted reminder
 * store, so this file says nothing on its own.
 */
class DataStoreSensitivePlaceMarks(private val dataStore: DataStore<Preferences>) : SensitivePlaceMarks {
    override val marked: Flow<Set<String>> =
        dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .map { it[KEY].orEmpty() }
            .distinctUntilChanged()

    override suspend fun mark(placeId: String, sensitive: Boolean) {
        dataStore.edit {
            val current = it[KEY].orEmpty()
            it[KEY] = if (sensitive) current + placeId else current - placeId
        }
    }

    override suspend fun clearAll() {
        dataStore.edit { it.remove(KEY) }
    }

    private companion object {
        val KEY = stringSetPreferencesKey("sensitive_place_ids")
    }
}
