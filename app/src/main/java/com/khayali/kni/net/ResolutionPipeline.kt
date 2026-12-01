package com.khayali.kni.net

import java.net.InetAddress
import java.util.LinkedHashSet

/**
 * Phase 1A resolver. A matching manual Host Override wins; otherwise the Android/JVM
 * system resolver is used. Custom DNS Profiles and strict DNS mode are later phases.
 */
class ResolutionPipeline(private val hostOverrides: HostOverrideEngine) {
    fun resolve(hostInput: String, port: Int): ResolvedTarget {
        require(port in 1..65535) { "Port must be between 1 and 65535" }

        if (IpValidator.isValidIp(hostInput)) {
            val ip = IpValidator.parseNumeric(hostInput).hostAddress.substringBefore('%')
            return ResolvedTarget(
                originalHostname = ip,
                port = port,
                resolvedIp = ip,
                allIps = listOf(ip),
                source = ResolutionSource.NUMERIC_IP,
                resolutionReason = "The request destination was already a numeric IP address",
            )
        }

        val hostname = HostnameNormalizer.normalize(hostInput)
        val override = hostOverrides.find(hostname, port)
        if (override != null) {
            val ip = IpValidator.parseNumeric(override.ipAddress).hostAddress.substringBefore('%')
            return ResolvedTarget(
                originalHostname = hostname,
                port = port,
                resolvedIp = ip,
                allIps = listOf(ip),
                source = ResolutionSource.MANUAL_EXACT,
                winningRuleId = override.id,
                resolutionReason = "Matched enabled manual Host Override rule ${override.id}",
            )
        }

        val addresses = try {
            InetAddress.getAllByName(hostname)
                .map { it.hostAddress.substringBefore('%') }
                .filter(IpValidator::isValidIp)
                .distinct()
        } catch (error: Exception) {
            throw ResolutionException("System DNS could not resolve $hostname", error)
        }

        if (addresses.isEmpty()) {
            throw ResolutionException("System DNS returned no usable IPv4/IPv6 addresses for $hostname")
        }
        val ordered = LinkedHashSet(addresses).toList()
        return ResolvedTarget(
            originalHostname = hostname,
            port = port,
            resolvedIp = ordered.first(),
            allIps = ordered,
            source = ResolutionSource.SYSTEM_DNS,
            resolutionReason = "Resolved by Android/JVM system DNS (${ordered.size} address(es))",
        )
    }
}
