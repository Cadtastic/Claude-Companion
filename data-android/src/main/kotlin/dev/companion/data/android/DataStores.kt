package dev.companion.data.android

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.preferencesDataStore

/** Non-secret settings overrides. A corrupt file resets to "no overrides" instead of crashing the launcher. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

/**
 * Encrypted secrets only. Excluded from backups and device transfer by the app's
 * backup rules. A corrupt file resets, and the user re-enters the API key.
 */
val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "secrets",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)
