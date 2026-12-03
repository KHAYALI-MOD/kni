package com.khayali.kni.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction

@Dao
interface DnsProfileDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun upsert(profile: DnsProfileEntity): Long

    @Query("SELECT * FROM dns_profiles WHERE id = :id LIMIT 1")
    fun findById(id: Long): DnsProfileEntity?

    @Query("SELECT * FROM dns_profiles WHERE profileKey = :key LIMIT 1")
    fun findByKey(key: String): DnsProfileEntity?

    @Query(
        """SELECT * FROM dns_profiles
           ORDER BY isPrimary DESC, isBackup DESC, enabled DESC, builtIn DESC, name COLLATE NOCASE""",
    )
    fun getAll(): List<DnsProfileEntity>

    @Query(
        """SELECT * FROM dns_profiles WHERE enabled = 1
           ORDER BY isPrimary DESC, isBackup DESC, id ASC""",
    )
    fun getEnabledOrdered(): List<DnsProfileEntity>

    @Query("UPDATE dns_profiles SET enabled = :enabled, updatedAt = :now WHERE id = :id")
    fun setEnabled(id: Long, enabled: Boolean, now: Long): Int

    @Query("UPDATE dns_profiles SET isPrimary = 0, updatedAt = :now")
    fun clearPrimary(now: Long): Int

    @Query("UPDATE dns_profiles SET isBackup = 0, updatedAt = :now")
    fun clearBackup(now: Long): Int

    @Query("UPDATE dns_profiles SET isPrimary = 1, isBackup = 0, enabled = 1, updatedAt = :now WHERE id = :id")
    fun promotePrimary(id: Long, now: Long): Int

    @Query("UPDATE dns_profiles SET isBackup = 1, isPrimary = 0, enabled = 1, updatedAt = :now WHERE id = :id")
    fun promoteBackup(id: Long, now: Long): Int

    @Transaction
    fun setPrimary(id: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (findById(id) == null) return false
        clearPrimary(now)
        return promotePrimary(id, now) > 0
    }

    @Transaction
    fun setBackup(id: Long, now: Long = System.currentTimeMillis()): Boolean {
        if (findById(id) == null) return false
        clearBackup(now)
        return promoteBackup(id, now) > 0
    }

    @Query(
        """UPDATE dns_profiles
           SET lastStatus = :status, lastError = :error, lastTestAt = :now, updatedAt = :now
           WHERE id = :id""",
    )
    fun updateTestStatus(id: Long, status: String, error: String?, now: Long): Int

    @Query("DELETE FROM dns_profiles WHERE id = :id AND builtIn = 0")
    fun deleteUserProfile(id: Long): Int
}
