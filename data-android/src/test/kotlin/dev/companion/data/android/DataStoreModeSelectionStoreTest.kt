package dev.companion.data.android

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class DataStoreModeSelectionStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun storeAt(file: File) = DataStoreModeSelectionStore(
        PreferenceDataStoreFactory.create(scope = scope) {
            file
        },
    )

    @Test
    fun nothingIsSelectedAtFirst() = runBlocking {
        val store = storeAt(File(folder.root, "settings.preferences_pb"))

        assertNull(store.selectedModeId.first())
    }

    @Test
    fun theLatestSelectionWins() = runBlocking {
        val store = storeAt(File(folder.root, "settings.preferences_pb"))

        store.select("deep")
        store.select("coach")

        assertEquals("coach", store.selectedModeId.first())
    }
}
