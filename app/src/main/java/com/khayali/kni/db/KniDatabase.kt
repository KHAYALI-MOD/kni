package com.khayali.kni.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [HostOverrideEntity::class, TrafficEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class KniDatabase : RoomDatabase() {
    abstract fun hostOverrideDao(): HostOverrideDao
    abstract fun trafficDao(): TrafficDao
}
