package com.khayali.kni.net

import com.khayali.kni.db.HostOverrideEntity
import java.net.InetAddress
import java.util.LinkedHashSet

/**
 * Resolution order for Proxy Mode:
 * exact manual mapping -> matching wildcard mapping -> Android/JVM system DNS.
 * Per-app rules and custom DNS profiles are added only when their source/engine exists.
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
        val exact = hostOverrides.findExact(hostname, port)
        if (exact != null) return fromOverride(hostname, port, exact, ResolutionSource.MANUAL_EXACT)

        val wildcard = hostOverrides.findWildcard(hostname, port)
        if (wildcard != null) return fromOverride(hostname, port, wildcard, ResolutionSource.MANUAL_WILDCARD)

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
            resolutionReason = "Resolved by Android/JVM system DNS (\${ordered.size} address(es))",
        )
    }

    private fun fromOverride(
        hostname: String,
        port: Int,
        rule: HostOverrideEntity,
        source: ResolutionSource,
    ): ResolvedTarget {
        val addresses = rule.orderedIpAddresses()
        val connectCandidates = if (rule.failoverEnabled) addresses else addresses.take(1)
        return ResolvedTarget(
            originalHostname = hostname,
            port = port,
            resolvedIp = addresses.first(),
            allIps = connectCandidates,
            source = source,
            winningRuleId = rule.id,
            resolutionReason = buildString {
                append(if (source == ResolutionSource.MANUAL_EXACT) "Matched exact" else "Matched wildcard")
                append(" manual Host Override rule \${rule.id}")
                append("; preferred IP \${addresses.first()}")
                if (connectCandidates.size > 1) append("; \${connectCandidates.size - 1} backup IP(s) available")
                if (!rule.failoverEnabled) append("; failover disabled")
            },
        )
    }
}
