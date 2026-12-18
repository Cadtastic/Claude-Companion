package dev.companion.data.android.history

import android.content.Context
import androidx.room3.Room
import androidx.test.core.app.ApplicationProvider
import dev.companion.data.android.history.HistoryDatabase.Companion.configure
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomHistoryStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val database = Room.inMemoryDatabaseBuilder<HistoryDatabase>(context).configure().build()
    private val store = RoomHistoryStore(database.messages())

    @After
    fun close() {
        database.close()
    }

    @Test
    fun recordsComeBackInInsertOrderPerConversation() = runBlocking {
        store.insert("c1", createdAtMillis = 10, payload = byteArrayOf(1))
        store.insert("c2", createdAtMillis = 11, payload = byteArrayOf(2))
        store.insert("c1", createdAtMillis = 10, payload = byteArrayOf(3))

        val records = store.records("c1")

        assertEquals(2, records.size)
        assertArrayEquals(byteArrayOf(1), records[0].payload)
        assertArrayEquals(byteArrayOf(3), records[1].payload)
        assertTrue(records[0].id < records[1].id)
    }

    @Test
    fun trimKeepsTheNewestOfEachConversation() = runBlocking {
        repeat(5) { store.insert("c1", it.toLong(), byteArrayOf(it.toByte())) }
        store.insert("c2", 0, byteArrayOf(9))
        repeat(3) { store.insert("c2", 10L + it, byteArrayOf(it.toByte())) }

        store.trim(keepLatest = 2)

        assertEquals(listOf(3L, 4L), store.records("c1").map { it.createdAtMillis })
        assertEquals(listOf(11L, 12L), store.records("c2").map { it.createdAtMillis })
    }

    @Test
    fun deleteOutsideAndClear() = runBlocking {
        store.insert("c1", 100, byteArrayOf(1))
        store.insert("c2", 200, byteArrayOf(2))
        store.insert("c3", 900, byteArrayOf(3))

        store.deleteOutside(oldestMillis = 150, newestMillis = 500)
        assertEquals(0, store.records("c1").size)
        assertEquals(1, store.records("c2").size)
        assertEquals(0, store.records("c3").size)

        store.clear()
        assertEquals(0, store.records("c2").size)
    }

    @Test
    fun observeEmitsAfterInsert() = runBlocking {
        assertEquals(0, store.observe("c1").first().size)
        store.insert("c1", 1, byteArrayOf(1))
        assertEquals(1, store.observe("c1").first { it.isNotEmpty() }.size)
    }
}
