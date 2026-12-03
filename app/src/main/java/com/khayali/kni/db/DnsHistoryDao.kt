package com.khayali.kni.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface DnsHistoryDao {
    @Insert
    fun insert(entity: DnsHistoryEntity): Long

    @Query("SELECT * FROM dns_history ORDER BY timestamp DESC LIMIT :limit")
    fun latest(limit: Int): List<DnsHistoryEntity>

    @Query("DELETE FROM dns_history WHERE id NOT IN (SELECT id FROM dns_history ORDER BY timestamp DESC LIMIT :maxRows)")
    fun trimTo(maxRows: Int)

    @Query("DELETE FROM dns_history")
    fun clear()
}
