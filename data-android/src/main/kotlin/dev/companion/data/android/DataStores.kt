package dev.companion.data.android

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore

/** Non-secret settings overrides. */
val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

/** Encrypted secrets only. Excluded from backups and device transfer by the app's backup rules. */
val Context.secretsDataStore: DataStore<Preferences> by preferencesDataStore(name = "secrets")
