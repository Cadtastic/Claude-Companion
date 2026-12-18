package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.data.config.SettingsOverrideStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** On-device settings overrides (layer 3), kept in DataStore. They never leave the device. */
class DataStoreSettingsOverrideStore(
    private val dataStore: DataStore<Preferences>,
) : SettingsOverrideStore {
    override val overrides: Flow<String?> = dataStore.data.map { it[KEY] }

    override suspend fun save(json: String) {
        dataStore.edit { it[KEY] = json }
    }

    private companion object {
        val KEY = stringPreferencesKey("settings_overrides_json")
    }
}
