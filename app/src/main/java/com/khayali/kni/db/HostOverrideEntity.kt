package com.khayali.kni.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "host_overrides",
    indices = [Index(value = ["ruleKey"], unique = true), Index(value = ["hostname"])],
)
data class HostOverrideEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val ruleKey: String,
    val hostname: String,
    val ipAddress: String,
    val port: Int?,
    val enabled: Boolean = true,
    val remark: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)
