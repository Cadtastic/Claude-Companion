package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.domain.port.ModeSelectionStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Keeps the mode dial's selection (F3) in the non-secret settings DataStore,
 * next to the on-device overrides. Only the mode ID is stored.
 */
class DataStoreModeSelectionStore(private val dataStore: DataStore<Preferences>) : ModeSelectionStore {
    // A read failure means "nothing selected": the dial falls back to the default mode.
    override val selectedModeId: Flow<String?> =
        dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .map { it[KEY] }
            .distinctUntilChanged()

    override suspend fun select(modeId: String) {
        dataStore.edit { it[KEY] = modeId }
    }

    private companion object {
        val KEY = stringPreferencesKey("selected_mode_id")
    }
}
