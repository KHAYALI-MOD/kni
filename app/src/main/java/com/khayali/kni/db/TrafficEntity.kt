package com.khayali.kni.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "traffic",
    indices = [Index(value = ["createdAt"]), Index(value = ["hostname"]), Index(value = ["favorite", "createdAt"])],
)
data class TrafficEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
    val method: String,
    val url: String,
    val hostname: String,
    val port: Int,
    val connectedIp: String?,
    val resolutionSource: String?,
    val protocol: String = "HTTP/1.1",
    val statusCode: Int?,
    val requestHeaders: String,
    val responseHeaders: String,
    val requestBodyPreview: ByteArray?,
    val responseBodyPreview: ByteArray?,
    val requestBodyTruncated: Boolean,
    val responseBodyTruncated: Boolean,
    val bytesUploaded: Long,
    val bytesDownloaded: Long,
    val durationMs: Long,
    val error: String? = null,
    @ColumnInfo(defaultValue = "0") val favorite: Boolean = false,
    val remark: String? = null,
    val tlsVersion: String? = null,
    val tlsSni: String? = null,
    val tlsAlpn: String? = null,
    val tlsCipherSuites: String? = null,
    val tlsHandshakeStatus: String? = null,
    val webSocketDataJson: String? = null,
)
