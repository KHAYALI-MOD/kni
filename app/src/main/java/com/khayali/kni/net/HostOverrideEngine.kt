package com.khayali.kni.net

import com.khayali.kni.db.HostOverrideDao
import com.khayali.kni.db.HostOverrideEntity

/** Phase 1A: exact global hostname mappings, optionally scoped to a TCP port. */
class HostOverrideEngine(private val dao: HostOverrideDao) {
    fun put(hostnameInput: String, ipAddressInput: String, port: Int? = null, remark: String? = null): Long {
        val hostname = HostnameNormalizer.normalize(hostnameInput)
        val ip = ipAddressInput.trim()
        require(IpValidator.isValidIp(ip)) { "IP address must be a numeric IPv4 or IPv6 address" }
        require(port == null || port in 1..65535) { "Port must be between 1 and 65535" }
        val canonicalIp = IpValidator.parseNumeric(ip).hostAddress.substringBefore('%')
        val ruleKey = "$hostname|${port ?: "*"}"
        val now = System.currentTimeMillis()
        return dao.upsert(
            HostOverrideEntity(
                ruleKey = ruleKey,
                hostname = hostname,
                ipAddress = canonicalIp,
                port = port,
                enabled = true,
                remark = remark?.trim()?.takeIf { it.isNotEmpty() },
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    fun find(hostnameInput: String, port: Int): HostOverrideEntity? {
        require(port in 1..65535) { "Port must be between 1 and 65535" }
        return dao.findEnabled(HostnameNormalizer.normalize(hostnameInput), port)
    }

    fun list(): List<HostOverrideEntity> = dao.getAll()
    fun delete(id: Long) = dao.deleteById(id)
}
