package com.khayali.kni.net

import com.khayali.kni.db.TrafficEntity
import java.util.Locale

data class HostOverrideSuggestion(
    val hostname: String,
    val port: Int,
)

/**
 * Builds a safe Host Override editor suggestion only for captured DNS/name-resolution failures.
 * It never invents an IP address; the user must provide a numeric destination.
 */
object HostOverrideFailureSuggestions {
    private val dnsFailureMarkers = listOf(
        "unknownhostexception",
        "unknown host",
        "no address associated with hostname",
        "temporary failure in name resolution",
        "no a/aaaa address",
        "no usable address",
        "all enabled dns profiles failed",
        "dns profile '",
        "android system dns timed out",
        "android system dns failed",
        "android system resolver could not resolve",
    )

    fun fromTraffic(item: TrafficEntity): HostOverrideSuggestion? {
        if (item.connectedIp != null) return null
        if (item.statusCode != null && item.statusCode != 502) return null
        if (item.port !in 1..65535) return null

        val error = item.error?.lowercase(Locale.ROOT) ?: return null
        if (dnsFailureMarkers.none(error::contains)) return null

        val hostname = runCatching {
            HostnameNormalizer.normalize(item.hostname)
        }.getOrNull() ?: return null

        return HostOverrideSuggestion(hostname = hostname, port = item.port)
    }
}
