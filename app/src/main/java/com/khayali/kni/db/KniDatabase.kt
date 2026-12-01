package com.khayali.kni.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [HostOverrideEntity::class, TrafficEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class KniDatabase : RoomDatabase() {
    abstract fun hostOverrideDao(): HostOverrideDao
    abstract fun trafficDao(): TrafficDao

    companion object {
        /** Adds Phase 2 rule metadata without discarding existing Phase 1A mappings. */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE host_overrides ADD COLUMN backupIps TEXT NOT NULL DEFAULT ''")
                database.execSQL("ALTER TABLE host_overrides ADD COLUMN favorite INTEGER NOT NULL DEFAULT 0")
                database.execSQL("ALTER TABLE host_overrides ADD COLUMN expiresAt INTEGER")
                database.execSQL("ALTER TABLE host_overrides ADD COLUMN failoverEnabled INTEGER NOT NULL DEFAULT 1")
            }
        }
    }
}
