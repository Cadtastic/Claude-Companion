package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.data.config.SettingsOverrideStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/** On-device settings overrides (layer 3), kept in DataStore. They never leave the device. */
class DataStoreSettingsOverrideStore(private val dataStore: DataStore<Preferences>) : SettingsOverrideStore {
    // A read failure falls back to "no overrides": the repo defaults still give a working launcher.
    override val overrides: Flow<String?> =
        dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .map { it[KEY] }
            // The same DataStore holds the mode dial's selection: a dial step must not re-merge every config layer.
            .distinctUntilChanged()

    override suspend fun save(json: String) {
        dataStore.edit { it[KEY] = json }
    }

    private companion object {
        val KEY = stringPreferencesKey("settings_overrides_json")
    }
}
