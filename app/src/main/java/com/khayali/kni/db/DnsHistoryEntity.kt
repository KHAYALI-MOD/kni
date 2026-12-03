package com.khayali.kni.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "dns_history",
    indices = [Index(value = ["timestamp"]), Index(value = ["queryName"]), Index(value = ["profileId"])],
)
data class DnsHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val timestamp: Long = System.currentTimeMillis(),
    val queryName: String,
    val queryType: Int,
    val responseCode: Int?,
    val responseText: String,
    val ttlSeconds: Long?,
    val profileId: Long?,
    val profileName: String,
    val resolverAddress: String,
    val transport: String,
    val elapsedMs: Long,
    val cacheHit: Boolean,
    val validationStatus: String,
    val sourceUid: Int? = null,
    val failureReason: String? = null,
)
