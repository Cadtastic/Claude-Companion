package dev.companion.data.android.capture

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class AtomicFileBlobStoreTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun readsWritesReplacesAndDeletes() {
        val store = AtomicFileBlobStore(File(folder.root, "captures.bin"))
        assertNull(store.read())

        store.write(byteArrayOf(1, 2, 3))
        assertArrayEquals(byteArrayOf(1, 2, 3), store.read())

        store.write(byteArrayOf(9))
        assertArrayEquals(byteArrayOf(9), store.read())

        store.delete()
        assertNull(store.read())
    }
}
