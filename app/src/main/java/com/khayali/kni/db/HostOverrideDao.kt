package com.khayali.kni.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface HostOverrideDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: HostOverrideEntity): Long

    @Query("SELECT * FROM host_overrides WHERE ruleKey = :ruleKey LIMIT 1")
    fun findByRuleKey(ruleKey: String): HostOverrideEntity?

    @Query("SELECT * FROM host_overrides WHERE id = :id LIMIT 1")
    fun findById(id: Long): HostOverrideEntity?

    @Query(
        """SELECT * FROM host_overrides
           WHERE hostname = :hostname AND enabled = 1
             AND (port IS NULL OR port = :port)
             AND (expiresAt IS NULL OR expiresAt > :now)
           ORDER BY CASE WHEN port = :port THEN 0 ELSE 1 END
           LIMIT 1""",
    )
    fun findEnabledExact(hostname: String, port: Int, now: Long): HostOverrideEntity?

    @Query(
        """SELECT * FROM host_overrides
           WHERE hostname LIKE '*.%' AND enabled = 1
             AND (port IS NULL OR port = :port)
             AND (expiresAt IS NULL OR expiresAt > :now)
             AND :hostname LIKE ('%.' || SUBSTR(hostname, 3))
           ORDER BY LENGTH(hostname) DESC,
                    CASE WHEN port = :port THEN 0 ELSE 1 END
           LIMIT 1""",
    )
    fun findEnabledWildcard(hostname: String, port: Int, now: Long): HostOverrideEntity?

    @Query("SELECT * FROM host_overrides ORDER BY favorite DESC, hostname COLLATE NOCASE, port")
    fun getAll(): List<HostOverrideEntity>

    @Query("UPDATE host_overrides SET enabled = :enabled, updatedAt = :now WHERE id = :id")
    fun setEnabled(id: Long, enabled: Boolean, now: Long): Int

    @Query("UPDATE host_overrides SET favorite = :favorite, updatedAt = :now WHERE id = :id")
    fun setFavorite(id: Long, favorite: Boolean, now: Long): Int

    @Query("DELETE FROM host_overrides WHERE id = :id")
    fun deleteById(id: Long)
}
