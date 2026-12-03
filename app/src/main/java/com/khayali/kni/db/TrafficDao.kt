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

    @Query("SELECT * FROM traffic WHERE id = :id LIMIT 1")
    fun byId(id: Long): TrafficEntity?

    @Query("SELECT * FROM traffic WHERE favorite = 1 ORDER BY createdAt DESC LIMIT :limit")
    fun favorites(limit: Int): List<TrafficEntity>

    @Query("""
        SELECT * FROM traffic
        WHERE (:favoritesOnly = 0 OR favorite = 1)
          AND (
              :query = ''
              OR hostname LIKE '%' || :query || '%'
              OR url LIKE '%' || :query || '%'
              OR connectedIp LIKE '%' || :query || '%'
              OR method LIKE '%' || :query || '%'
              OR protocol LIKE '%' || :query || '%'
          )
        ORDER BY createdAt DESC
        LIMIT :limit
    """)
    fun search(query: String, favoritesOnly: Boolean, limit: Int): List<TrafficEntity>

    @Query("UPDATE traffic SET favorite = :favorite WHERE id = :id")
    fun setFavorite(id: Long, favorite: Boolean)

    @Query("UPDATE traffic SET remark = :remark WHERE id = :id")
    fun setRemark(id: Long, remark: String?)

    @Query("DELETE FROM traffic WHERE id = :id")
    fun deleteById(id: Long)

    @Query("DELETE FROM traffic WHERE favorite = 0 AND id NOT IN (SELECT id FROM traffic WHERE favorite = 0 ORDER BY createdAt DESC LIMIT :maxRows)")
    fun trimTo(maxRows: Int)
}
