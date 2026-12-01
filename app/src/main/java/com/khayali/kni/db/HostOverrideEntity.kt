package com.khayali.kni.db

import androidx.room.ColumnInfo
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
    /** Preferred numeric IP; retaining this column preserves Phase 1A rows. */
    val ipAddress: String,
    @ColumnInfo(defaultValue = "''") val backupIps: String = "",
    val port: Int?,
    val enabled: Boolean = true,
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
    val remark: String? = null,
    val expiresAt: Long? = null,
    @ColumnInfo(defaultValue = "1") val failoverEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
) {
    fun orderedIpAddresses(): List<String> =
        (listOf(ipAddress) + backupIps.split(',').map { it.trim() }.filter { it.isNotEmpty() })
            .distinct()
}
