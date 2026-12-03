package com.khayali.kni.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "dns_profiles",
    indices = [Index(value = ["profileKey"], unique = true), Index(value = ["enabled", "isPrimary", "isBackup"])],
)
data class DnsProfileEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val profileKey: String,
    val name: String,
    /** SYSTEM, UDP, TCP, DOT or DOH. DoQ is intentionally not exposed without a real QUIC engine. */
    val protocol: String,
    val serverAddress: String? = null,
    val port: Int = 53,
    val dohUrl: String? = null,
    val tlsHostname: String? = null,
    @ColumnInfo(defaultValue = "''") val bootstrapIps: String = "",
    @ColumnInfo(defaultValue = "3000") val timeoutMs: Int = 3_000,
    @ColumnInfo(defaultValue = "1") val retries: Int = 1,
    @ColumnInfo(defaultValue = "1") val failoverEnabled: Boolean = true,
    @ColumnInfo(defaultValue = "0") val strictMode: Boolean = false,
    @ColumnInfo(defaultValue = "0") val dnssecEnabled: Boolean = false,
    @ColumnInfo(defaultValue = "0") val enabled: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isPrimary: Boolean = false,
    @ColumnInfo(defaultValue = "0") val isBackup: Boolean = false,
    @ColumnInfo(defaultValue = "0") val builtIn: Boolean = false,
    @ColumnInfo(defaultValue = "'NEVER_TESTED'") val lastStatus: String = "NEVER_TESTED",
    val lastError: String? = null,
    val lastTestAt: Long? = null,
    val notes: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
)
