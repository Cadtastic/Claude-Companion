package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import dev.companion.domain.port.TextScaleStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import java.io.IOException

/**
 * Keeps the text size picked on the device in the non-secret settings
 * DataStore, next to the mode dial's selection. Only the number is stored.
 */
class DataStoreTextScaleStore(private val dataStore: DataStore<Preferences>) : TextScaleStore {
    // A read failure means "nothing picked": the configured default applies.
    override val textScale: Flow<Float?> =
        dataStore.data
            .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
            .map { it[KEY] }
            .distinctUntilChanged()

    override suspend fun set(scale: Float) {
        dataStore.edit { it[KEY] = scale }
    }

    override suspend fun clear() {
        dataStore.edit { it.remove(KEY) }
    }

    private companion object {
        val KEY = floatPreferencesKey("text_scale")
    }
}
