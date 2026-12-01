package com.khayali.kni.db

import androidx.room.Entity
import androidx.room.Index

@Entity(
    tableName = "dns_cache",
    primaryKeys = ["queryName", "queryType"],
    indices = [Index(value = ["expiresAt"])],
)
data class DnsCacheEntity(
    val queryName: String,
    val queryType: Int,
    val responseCode: Int,
    val answersText: String,
    val ttlSeconds: Long,
    val profileId: Long?,
    val profileName: String,
    val resolverAddress: String,
    val transport: String,
    val validationStatus: String,
    val storedAt: Long,
    val expiresAt: Long,
)
