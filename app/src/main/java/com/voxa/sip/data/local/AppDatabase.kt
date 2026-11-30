package com.voxa.sip.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

internal const val DATABASE_VERSION = 4

@Database(entities = [ContactEntity::class, CallLogEntity::class], version = DATABASE_VERSION, exportSchema = true)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun callLogDao(): CallLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * Statements that make the `contacts` table match the v3 entity.
         *
         * The table arrived with database version 3, but no migration created it for
         * installs upgrading from version 2: Room validated the schema after the 2 -> 3
         * migration, found `contacts` missing and threw, so the app died every time it
         * touched the database. The table is a cache of the device address book, so a
         * table with the wrong shape is rebuilt: ALTER TABLE cannot add a primary key.
         */
        internal fun contactsMigrationStatements(existingColumns: Set<String>): List<String> = when {
            existingColumns.isEmpty() -> listOf(MigrationDdl.CREATE_CONTACTS)
            !existingColumns.containsAll(MigrationDdl.CONTACTS_COLUMNS) ->
                listOf("DROP TABLE IF EXISTS `contacts`", MigrationDdl.CREATE_CONTACTS)
            else -> emptyList()
        }

        private fun tableColumns(db: SupportSQLiteDatabase, table: String): Set<String> {
            val cols = mutableSetOf<String>()
            db.query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                if (nameIdx < 0) return emptySet()
                while (cursor.moveToNext()) cols.add(cursor.getString(nameIdx))
            }
            return cols
        }

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(MigrationDdl.CREATE_CALL_LOGS)
            }
        }

        /**
         * Statements that bring `call_logs` up to the v3+ entity.
         */
        internal fun callLogsMigrationStatements(existingColumns: Set<String>): List<String> = when {
            existingColumns.isEmpty() -> listOf(MigrationDdl.CREATE_CALL_LOGS)
            else -> buildList {
                if ("disconnectCode" !in existingColumns) {
                    add("ALTER TABLE `call_logs` ADD COLUMN `disconnectCode` INTEGER")
                }
                if ("disconnectReason" !in existingColumns) {
                    add("ALTER TABLE `call_logs` ADD COLUMN `disconnectReason` TEXT")
                }
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                contactAndCallLogRepair(db)
            }
        }

        /**
         * Repairs databases that were already stamped at version 3 by a build whose
         * 2 -> 3 migration never created `contacts`. Those installs never run a
         * migration again, so they kept dying on the first contacts query until the
         * version was bumped: the same repair now runs as an ordinary upgrade step.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                contactAndCallLogRepair(db)
            }
        }

        private fun contactAndCallLogRepair(db: SupportSQLiteDatabase) {
            contactsMigrationStatements(tableColumns(db, "contacts")).forEach(db::execSQL)
            callLogsMigrationStatements(tableColumns(db, "call_logs")).forEach(db::execSQL)
        }

        val MIGRATIONS: Array<Migration> = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "voxa_database"
                )
                    .addMigrations(*MIGRATIONS)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}

/**
 * Table definitions Room validates after every migration. A migration that forgets one
 * of these tables makes Room throw `IllegalStateException` on the first database access,
 * which kills the app on launch.
 */
internal object MigrationDdl {
    const val CREATE_CALL_LOGS = "CREATE TABLE IF NOT EXISTS `call_logs` (" +
        "`id` TEXT NOT NULL, `accountId` TEXT NOT NULL, `remoteUri` TEXT NOT NULL, " +
        "`remoteDisplayName` TEXT NOT NULL, `direction` TEXT NOT NULL, `missed` INTEGER NOT NULL, " +
        "`timestampMs` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, " +
        "`disconnectCode` INTEGER, `disconnectReason` TEXT, PRIMARY KEY(`id`))"

    const val CREATE_CONTACTS = "CREATE TABLE IF NOT EXISTS `contacts` (" +
        "`id` TEXT NOT NULL, `name` TEXT NOT NULL, `numbers` TEXT NOT NULL, " +
        "`photoUri` TEXT, `isFavorite` INTEGER NOT NULL, PRIMARY KEY(`id`))"

    val CONTACTS_COLUMNS = setOf("id", "name", "numbers", "photoUri", "isFavorite")

    val tables = mapOf("call_logs" to CREATE_CALL_LOGS, "contacts" to CREATE_CONTACTS)
}
