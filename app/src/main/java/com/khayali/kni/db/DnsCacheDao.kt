package com.khayali.kni.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface DnsCacheDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: DnsCacheEntity)

    @Query("SELECT * FROM dns_cache WHERE queryName = :name AND queryType = :type AND expiresAt > :now LIMIT 1")
    fun findFresh(name: String, type: Int, now: Long): DnsCacheEntity?

    @Query("DELETE FROM dns_cache WHERE expiresAt <= :now")
    fun deleteExpired(now: Long): Int

    @Query("DELETE FROM dns_cache")
    fun clear(): Int

    @Query("SELECT COUNT(*) FROM dns_cache WHERE expiresAt > :now")
    fun countFresh(now: Long): Int

    @Query(
        "DELETE FROM dns_cache WHERE rowid NOT IN (SELECT rowid FROM dns_cache ORDER BY storedAt DESC LIMIT :maxRows)",
    )
    fun trimTo(maxRows: Int): Int

}
