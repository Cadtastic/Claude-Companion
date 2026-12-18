package dev.companion.data.android.history

import android.content.Context
import androidx.room3.Room
import androidx.room3.testing.MigrationTestHelper
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import dev.companion.data.android.history.HistoryDatabase.Companion.configure
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Guards the committed schemas in `data-android/schemas` (ADR-0011): the
 * exported schema must match the code, and every older version must migrate
 * to the current one without losing data.
 */
@RunWith(RobolectricTestRunner::class)
class HistoryDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val file = context.getDatabasePath(TEST_DB)

    @get:Rule
    val helper =
        MigrationTestHelper(
            instrumentation = InstrumentationRegistry.getInstrumentation(),
            file = file,
            driver = AndroidSQLiteDriver(),
            databaseClass = HistoryDatabase::class,
        )

    @Test
    fun committedSchemaMatchesTheCode() = runBlocking {
        helper.createDatabase(HistoryDatabase.VERSION).close()

        // Room checks the schema identity when it opens; a mismatch throws here.
        val database =
            Room
                .databaseBuilder<HistoryDatabase>(context = context, name = file.absolutePath)
                .configure()
                .build()
        try {
            assertEquals(0, database.messages().forConversation("any").size)
        } finally {
            database.close()
        }
    }

    @Test
    fun everyOlderVersionMigratesToTheCurrentOne() = runBlocking {
        for (version in 1 until HistoryDatabase.VERSION) {
            file.delete()
            helper.createDatabase(version).close()
            helper.runMigrationsAndValidate(HistoryDatabase.VERSION, HistoryMigrations.ALL.toList()).close()
        }
    }

    private companion object {
        const val TEST_DB = "history-migration-test.db"
    }
}
