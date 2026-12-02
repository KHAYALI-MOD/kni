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

    @Query("SELECT * FROM traffic WHERE favorite = 1 ORDER BY createdAt DESC LIMIT :limit")
    fun favorites(limit: Int): List<TrafficEntity>

    @Query("UPDATE traffic SET favorite = :favorite WHERE id = :id")
    fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE traffic SET remark = :remark WHERE id = :id")
    fun setRemark(id: Long, remark: String?)

    @Query("DELETE FROM traffic WHERE id = :id")
    fun deleteById(id: Long)

    @Query("DELETE FROM traffic WHERE id NOT IN (SELECT id FROM traffic ORDER BY createdAt DESC LIMIT :maxRows)")
    fun trimTo(maxRows: Int)
}
