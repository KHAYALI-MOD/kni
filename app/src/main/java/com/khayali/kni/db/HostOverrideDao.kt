package com.khayali.kni.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface HostOverrideDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(entity: HostOverrideEntity): Long

    @Query(
        """SELECT * FROM host_overrides
           WHERE hostname = :hostname AND enabled = 1
             AND (port IS NULL OR port = :port)
           ORDER BY CASE WHEN port = :port THEN 0 ELSE 1 END
           LIMIT 1""",
    )
    fun findEnabled(hostname: String, port: Int): HostOverrideEntity?

    @Query("SELECT * FROM host_overrides ORDER BY hostname COLLATE NOCASE, port")
    fun getAll(): List<HostOverrideEntity>

    @Query("DELETE FROM host_overrides WHERE id = :id")
    fun deleteById(id: Long)
}
