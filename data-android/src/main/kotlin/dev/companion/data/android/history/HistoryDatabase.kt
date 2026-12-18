package dev.companion.data.android.history

import android.content.Context
import androidx.room3.Database
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.migration.Migration
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.Dispatchers

/**
 * Conversation history (ADR-0010). Schemas are exported to `data-android/schemas`
 * and committed; every version bump needs a migration in [HistoryMigrations]
 * and passes `HistoryDatabaseMigrationTest`.
 */
@Database(entities = [MessageEntity::class], version = HistoryDatabase.VERSION, exportSchema = true)
abstract class HistoryDatabase : RoomDatabase() {
    abstract fun messages(): MessageDao

    companion object {
        const val VERSION: Int = 1
        const val FILE_NAME: String = "history.db"

        /**
         * Opens the on-device database. The platform SQLite driver avoids
         * bundling a second SQLite. A downgrade (side-loading an older build)
         * drops history rather than crash the launcher; upgrades never do.
         */
        fun open(context: Context): HistoryDatabase = Room
            .databaseBuilder<HistoryDatabase>(
                context = context.applicationContext,
                name = context.getDatabasePath(FILE_NAME).absolutePath,
            ).configure()
            .build()

        internal fun RoomDatabase.Builder<HistoryDatabase>.configure(): RoomDatabase.Builder<HistoryDatabase> =
            setDriver(AndroidSQLiteDriver())
                .setQueryCoroutineContext(Dispatchers.IO)
                .addMigrations(*HistoryMigrations.ALL)
                .fallbackToDestructiveMigrationOnDowngrade(dropAllTables = true)
    }
}

/** Every schema migration, oldest first. Empty until version 2. */
object HistoryMigrations {
    val ALL: Array<Migration> = emptyArray()
}
