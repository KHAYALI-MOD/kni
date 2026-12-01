package com.khayali.kni.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface TrafficDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insert(entity: TrafficEntity): Long

    @Query("SELECT * FROM traffic ORDER BY createdAt DESC LIMIT :limit")
    fun latest(limit: Int): List<TrafficEntity>

    @Query("DELETE FROM traffic WHERE id NOT IN (SELECT id FROM traffic ORDER BY createdAt DESC LIMIT :maxRows)")
    fun trimTo(maxRows: Int)
}
