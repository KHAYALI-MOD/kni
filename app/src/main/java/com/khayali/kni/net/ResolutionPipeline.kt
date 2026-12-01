package com.khayali.kni.net

import com.khayali.kni.db.HostOverrideEntity
import com.khayali.kni.dns.DnsResolverEngine

/**
 * Actual KNI outbound resolution path:
 * numeric input -> exact Host Override -> wildcard Host Override -> configured DNS Profiles.
 */
class ResolutionPipeline(
    private val hostOverrides: HostOverrideEngine,
    private val dnsResolver: DnsResolverEngine? = null,
) {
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

        val resolver = dnsResolver
            ?: throw ResolutionException("KNI DNS Engine is not initialized for $hostname")
        val dns = resolver.resolveAddresses(hostname, port)
        return ResolvedTarget(
            originalHostname = hostname,
            port = port,
            resolvedIp = dns.addresses.first(),
            allIps = dns.addresses,
            source = if (dns.source == "SYSTEM_DNS") ResolutionSource.SYSTEM_DNS else ResolutionSource.CUSTOM_DNS,
            resolutionReason = dns.reason,
            resolverProfileId = dns.profileId,
            resolverProfileName = dns.profileName,
            dnsTransport = dns.transport,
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
