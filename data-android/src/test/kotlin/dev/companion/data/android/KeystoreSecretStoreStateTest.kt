package dev.companion.data.android

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.companion.domain.port.ApiKeyState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** The stored choice only: sealing needs a real Android Keystore, so a saved key is written as ciphertext here. */
class KeystoreSecretStoreStateTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun dataStore(): DataStore<Preferences> = PreferenceDataStoreFactory.create(scope = scope) {
        File(folder.root, "secrets.preferences_pb")
    }

    @Test
    fun nothingIsDecidedAtFirst() = runBlocking {
        assertEquals(ApiKeyState.UNDECIDED, KeystoreSecretStore(dataStore()).keyState.first())
    }

    @Test
    fun skippingRemovesAStoredKeyAndIsRemembered() = runBlocking {
        val data = dataStore()
        data.edit { it[stringPreferencesKey("anthropic_api_key_encrypted")] = "ciphertext" }
        val store = KeystoreSecretStore(data)
        assertEquals(ApiKeyState.SAVED, store.keyState.first())

        store.skipApiKey()

        assertEquals(ApiKeyState.SKIPPED, store.keyState.first())
        assertEquals(null, store.apiKey())
    }

    // The duress wipe relies on this to end on the first-run screen (ADR-0023).
    @Test
    fun clearingForgetsTheChoiceToo() = runBlocking {
        val store = KeystoreSecretStore(dataStore())
        store.skipApiKey()

        store.clearApiKey()

        assertEquals(ApiKeyState.UNDECIDED, store.keyState.first())
    }
}
