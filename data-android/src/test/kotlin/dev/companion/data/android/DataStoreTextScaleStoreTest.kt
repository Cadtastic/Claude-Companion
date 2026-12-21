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

class DataStoreTextScaleStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @After
    fun tearDown() {
        scope.cancel()
    }

    private fun storeAt(file: File) = DataStoreTextScaleStore(
        PreferenceDataStoreFactory.create(scope = scope) {
            file
        },
    )

    @Test
    fun nothingIsPickedAtFirst() = runBlocking {
        val store = storeAt(File(folder.root, "settings.preferences_pb"))

        assertNull(store.textScale.first())
    }

    @Test
    fun theLatestPickWinsAndClearForgetsIt() = runBlocking {
        val store = storeAt(File(folder.root, "settings.preferences_pb"))

        store.set(1.5f)
        store.set(1.75f)
        assertEquals(1.75f, store.textScale.first()!!, 0.0001f)

        store.clear()
        assertNull(store.textScale.first())
    }
}
