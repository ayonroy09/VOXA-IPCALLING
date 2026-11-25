package com.voxa.sip.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities = [ContactEntity::class, CallLogEntity::class], version = 3, exportSchema = true)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun contactDao(): ContactDao
    abstract fun callLogDao(): CallLogDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `call_logs` (" +
                        "`id` TEXT NOT NULL, `accountId` TEXT NOT NULL, `remoteUri` TEXT NOT NULL, " +
                        "`remoteDisplayName` TEXT NOT NULL, `direction` TEXT NOT NULL, `missed` INTEGER NOT NULL, " +
                        "`timestampMs` INTEGER NOT NULL, `durationSeconds` INTEGER NOT NULL, " +
                        "`disconnectCode` INTEGER, `disconnectReason` TEXT, PRIMARY KEY(`id`))"
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Ensure disconnect metadata columns exist when upgrading from v2
                val cursor = db.query("PRAGMA table_info(`call_logs`)")
                val cols = mutableSetOf<String>()
                cursor.use {
                    val nameIdx = it.getColumnIndex("name")
                    while (it.moveToNext()) {
                        if (nameIdx >= 0) cols.add(it.getString(nameIdx))
                    }
                }
                if ("disconnectCode" !in cols) {
                    db.execSQL("ALTER TABLE `call_logs` ADD COLUMN `disconnectCode` INTEGER")
                }
                if ("disconnectReason" !in cols) {
                    db.execSQL("ALTER TABLE `call_logs` ADD COLUMN `disconnectReason` TEXT")
                }
            }
        }

        fun getDatabase(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "voxa_database"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                    .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
