package com.khayali.kni.dns

import com.khayali.kni.db.DnsProfileDao
import com.khayali.kni.db.DnsProfileEntity
import com.khayali.kni.net.IpValidator
import java.util.UUID

/**
 * Validates and manages local DNS profiles. System DNS is the default primary;
 * Cloudflare Gateway examples are seeded disabled and never activate Android DNS.
 */
class DnsProfileEngine(private val dao: DnsProfileDao) {
    fun ensureBuiltIns() {
        if (dao.findByKey(SYSTEM_KEY) == null) {
            dao.upsert(
                DnsProfileEntity(
                    profileKey = SYSTEM_KEY,
                    name = "System DNS",
                    protocol = DnsProfileProtocol.SYSTEM.name,
                    enabled = true,
                    // Preserve an already selected user primary when built-ins are first initialized.
                    isPrimary = dao.getAll().none { it.isPrimary },
                    builtIn = true,
                    notes = "Uses Android's configured system resolver for KNI queries.",
                ),
            )
        }
        if (dao.findByKey(CLOUDFLARE_DOT_KEY) == null) {
            dao.upsert(
                DnsProfileEntity(
                    profileKey = CLOUDFLARE_DOT_KEY,
                    name = "KHAYALI CLOUDFARE GATEWAY",
                    protocol = DnsProfileProtocol.DOT.name,
                    serverAddress = CLOUDFLARE_HOST,
                    port = 853,
                    tlsHostname = CLOUDFLARE_HOST,
                    enabled = false,
                    builtIn = true,
                    notes = "Gateway DoT profile from the master prompt. Not activated automatically.",
                ),
            )
        }
        if (dao.findByKey(CLOUDFLARE_DOH_KEY) == null) {
            dao.upsert(
                DnsProfileEntity(
                    profileKey = CLOUDFLARE_DOH_KEY,
                    name = "KHAYALI CLOUDFARE GATEWAY - DoH (derived)",
                    protocol = DnsProfileProtocol.DOH.name,
                    port = 443,
                    dohUrl = CLOUDFLARE_DOH_URL,
                    tlsHostname = CLOUDFLARE_HOST,
                    enabled = false,
                    builtIn = true,
                    notes = "Candidate URL derived from Cloudflare's location-based DoH template; verify it in the Gateway dashboard before activation.",
                ),
            )
        }
        if (dao.getAll().none { it.isPrimary }) {
            dao.findByKey(SYSTEM_KEY)?.let { dao.setPrimary(it.id) }
        }
    }

    fun list(): List<DnsProfileEntity> {
        ensureBuiltIns()
        return dao.getAll()
    }

    fun activeProfiles(): List<DnsProfileEntity> {
        ensureBuiltIns()
        return dao.getEnabledOrdered()
    }

    fun save(
        id: Long? = null,
        name: String,
        protocol: DnsProfileProtocol,
        serverAddress: String?,
        port: Int,
        dohUrl: String?,
        tlsHostname: String?,
        bootstrapIps: String,
        timeoutMs: Int,
        retries: Int,
        failoverEnabled: Boolean,
        strictMode: Boolean,
        dnssecEnabled: Boolean,
        enabled: Boolean,
        notes: String?,
    ): Long {
        val cleanName = name.trim()
        require(cleanName.isNotEmpty()) { "DNS profile name is required" }
        require(cleanName.length <= 80) { "DNS profile name is too long" }
        require(port in 1..65535 || protocol == DnsProfileProtocol.SYSTEM) { "DNS port is out of range" }
        require(timeoutMs in 250..30_000) { "Timeout must be between 250 and 30000 ms" }
        require(retries in 0..5) { "Retries must be between 0 and 5" }

        val server = serverAddress?.trim()?.takeIf { it.isNotEmpty() }
        val tls = tlsHostname?.trim()?.takeIf { it.isNotEmpty() }
        val url = dohUrl?.trim()?.takeIf { it.isNotEmpty() }
        val bootstrap = normalizeBootstrapList(bootstrapIps)

        when (protocol) {
            DnsProfileProtocol.SYSTEM -> Unit
            DnsProfileProtocol.UDP, DnsProfileProtocol.TCP -> {
                require(!server.isNullOrBlank()) { "DNS server IP or hostname is required" }
            }
            DnsProfileProtocol.DOT -> {
                require(!server.isNullOrBlank()) { "DoT server hostname or IP is required" }
                require(!tls.isNullOrBlank() && !IpValidator.isValidIp(tls)) {
                    "DoT requires a DNS TLS hostname for SNI and certificate verification"
                }
            }
            DnsProfileProtocol.DOH -> {
                require(!url.isNullOrBlank() && url.startsWith("https://", ignoreCase = true)) {
                    "DoH requires an HTTPS URL ending in the DNS message endpoint"
                }
                val parsedHost = runCatching { java.net.URI(url).host }.getOrNull()
                require(!parsedHost.isNullOrBlank()) { "DoH URL hostname is invalid" }
                require(tls.isNullOrBlank() || tls.equals(parsedHost, ignoreCase = true)) {
                    "DoH TLS hostname must match the HTTPS URL hostname"
                }
                require(!strictMode || bootstrap.isNotBlank()) {
                    "Strict DoH requires at least one numeric bootstrap IP"
                }
            }
        }

        val now = System.currentTimeMillis()
        val previous = id?.let { dao.findById(it) }
        require(previous?.builtIn != true) { "Built-in DNS profiles cannot be edited in place" }
        val entity = DnsProfileEntity(
            id = previous?.id ?: 0L,
            profileKey = previous?.profileKey ?: "custom-${UUID.randomUUID()}",
            name = cleanName,
            protocol = protocol.name,
            serverAddress = server,
            port = if (protocol == DnsProfileProtocol.SYSTEM) 0 else port,
            dohUrl = url,
            tlsHostname = tls,
            bootstrapIps = bootstrap,
            timeoutMs = timeoutMs,
            retries = retries,
            failoverEnabled = failoverEnabled,
            strictMode = strictMode,
            dnssecEnabled = dnssecEnabled,
            enabled = enabled,
            isPrimary = previous?.isPrimary ?: false,
            isBackup = previous?.isBackup ?: false,
            builtIn = false,
            lastStatus = previous?.lastStatus ?: "NEVER_TESTED",
            lastError = previous?.lastError,
            lastTestAt = previous?.lastTestAt,
            notes = notes?.trim()?.takeIf { it.isNotEmpty() },
            createdAt = previous?.createdAt ?: now,
            updatedAt = now,
        )
        return dao.upsert(entity)
    }

    fun setEnabled(id: Long, enabled: Boolean): Boolean {
        val profile = dao.findById(id) ?: return false
        if (profile.builtIn && profile.protocol == DnsProfileProtocol.SYSTEM.name && !enabled) {
            require(dao.getAll().any { it.enabled && it.id != id }) {
                "Enable another DNS profile before disabling System DNS"
            }
        }
        return dao.setEnabled(id, enabled, System.currentTimeMillis()) > 0
    }

    fun setPrimary(id: Long): Boolean {
        val profile = dao.findById(id) ?: return false
        if (!profile.enabled && dao.setEnabled(id, true, System.currentTimeMillis()) == 0) return false
        return dao.setPrimary(id)
    }

    fun setBackup(id: Long): Boolean {
        val profile = dao.findById(id) ?: return false
        if (!profile.enabled && dao.setEnabled(id, true, System.currentTimeMillis()) == 0) return false
        return dao.setBackup(id)
    }

    fun duplicate(id: Long): Long {
        val source = dao.findById(id) ?: throw IllegalArgumentException("DNS profile was not found")
        val now = System.currentTimeMillis()
        return dao.upsert(
            source.copy(
                id = 0L,
                profileKey = "custom-${UUID.randomUUID()}",
                name = "${source.name} (copy)",
                enabled = false,
                isPrimary = false,
                isBackup = false,
                builtIn = false,
                lastStatus = "NEVER_TESTED",
                lastError = null,
                lastTestAt = null,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    fun delete(id: Long): Boolean {
        val profile = dao.findById(id) ?: return false
        require(!profile.builtIn) { "Built-in DNS profiles cannot be deleted" }
        return dao.deleteUserProfile(id) > 0
    }

    fun updateTestStatus(id: Long, status: String, error: String? = null) {
        dao.updateTestStatus(id, status, error, System.currentTimeMillis())
    }

    private fun normalizeBootstrapList(value: String): String {
        val entries = value.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        val normalized = entries.map { input ->
            require(IpValidator.isValidIp(input)) {
                "Bootstrap entries must be numeric IPv4/IPv6 addresses: $input"
            }
            IpValidator.parseNumeric(input).hostAddress.substringBefore('%')
        }.distinct()
        require(normalized.size <= 8) { "A profile can contain at most eight bootstrap IPs" }
        return normalized.joinToString(",")
    }

    companion object {
        const val SYSTEM_KEY = "builtin-system"
        const val CLOUDFLARE_DOT_KEY = "builtin-khayali-cloudflare-dot"
        const val CLOUDFLARE_DOH_KEY = "builtin-khayali-cloudflare-doh"
        const val CLOUDFLARE_HOST = "5sxvnrkmg5.cloudflare-gateway.com"
        const val CLOUDFLARE_DOH_URL =
            "https://5sxvnrkmg5.cloudflare-gateway.com/dns-query"
    }
}
