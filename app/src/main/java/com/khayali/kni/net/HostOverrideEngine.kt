package com.khayali.kni.net

import com.khayali.kni.db.HostOverrideDao
import com.khayali.kni.db.HostOverrideEntity

/** Exact and wildcard global Host Overrides for KNI-controlled outbound sockets. */
class HostOverrideEngine(private val dao: HostOverrideDao) {
    fun put(
        hostnameInput: String,
        ipAddressInput: String,
        port: Int? = null,
        remark: String? = null,
        backupIpsInput: List<String> = emptyList(),
        expiresAt: Long? = null,
        failoverEnabled: Boolean? = null,
    ): Long {
        val hostname = HostnameNormalizer.normalizePattern(hostnameInput)
        require(port == null || port in 1..65535) { "Port must be between 1 and 65535" }

        val preferredIp = canonicalIp(ipAddressInput)
        val backupIps = backupIpsInput
            .map(::canonicalIp)
            .filterNot { it == preferredIp }
            .distinct()
        val now = System.currentTimeMillis()
        require(expiresAt == null || expiresAt > now) { "Expiration must be in the future" }

        val ruleKey = "$hostname|\${port ?: "*"}"
        val previous = dao.findByRuleKey(ruleKey)
        val entity = HostOverrideEntity(
            id = previous?.id ?: 0L,
            ruleKey = ruleKey,
            hostname = hostname,
            ipAddress = preferredIp,
            backupIps = backupIps.joinToString(","),
            port = port,
            enabled = previous?.enabled ?: true,
            favorite = previous?.favorite ?: false,
            remark = remark?.trim()?.takeIf { it.isNotEmpty() },
            expiresAt = expiresAt,
            failoverEnabled = failoverEnabled ?: previous?.failoverEnabled ?: true,
            createdAt = previous?.createdAt ?: now,
            updatedAt = now,
        )
        return dao.upsert(entity)
    }

    fun findExact(hostnameInput: String, port: Int): HostOverrideEntity? {
        require(port in 1..65535) { "Port must be between 1 and 65535" }
        return dao.findEnabledExact(
            HostnameNormalizer.normalize(hostnameInput),
            port,
            System.currentTimeMillis(),
        )
    }

    fun findWildcard(hostnameInput: String, port: Int): HostOverrideEntity? {
        require(port in 1..65535) { "Port must be between 1 and 65535" }
        return dao.findEnabledWildcard(
            HostnameNormalizer.normalize(hostnameInput),
            port,
            System.currentTimeMillis(),
        )
    }

    fun findById(id: Long): HostOverrideEntity? = dao.findById(id)

    fun list(): List<HostOverrideEntity> = dao.getAll()

    fun setEnabled(id: Long, enabled: Boolean): Boolean =
        dao.setEnabled(id, enabled, System.currentTimeMillis()) > 0

    fun setFavorite(id: Long, favorite: Boolean): Boolean =
        dao.setFavorite(id, favorite, System.currentTimeMillis()) > 0

    fun delete(id: Long) = dao.deleteById(id)

    private fun canonicalIp(value: String): String {
        val input = value.trim()
        require(IpValidator.isValidIp(input)) {
            "IP address must be a numeric IPv4 or IPv6 address"
        }
        return IpValidator.parseNumeric(input).hostAddress.substringBefore('%')
    }
}
