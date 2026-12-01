package com.khayali.kni.net

import com.khayali.kni.db.HostOverrideDao
import com.khayali.kni.db.HostOverrideEntity
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostOverrideEngineTest {
    @Test
    fun storesPreferredAndDistinctBackupIps() {
        val dao = FakeHostOverrideDao()
        val engine = HostOverrideEngine(dao)
        val expiry = System.currentTimeMillis() + 60_000L

        engine.put(
            hostnameInput = "api.example.com",
            ipAddressInput = "192.0.2.10",
            port = 443,
            backupIpsInput = listOf("192.0.2.11", "192.0.2.10", "192.0.2.12"),
            expiresAt = expiry,
        )

        val row = engine.list().single()
        assertEquals("192.0.2.10", row.ipAddress)
        assertEquals("192.0.2.11,192.0.2.12", row.backupIps)
        assertEquals(listOf("192.0.2.10", "192.0.2.11", "192.0.2.12"), row.orderedIpAddresses())
        assertEquals(expiry, row.expiresAt)
    }

    @Test
    fun exactMappingHasPriorityAndWildcardAppliesToOtherSubdomains() {
        val engine = HostOverrideEngine(FakeHostOverrideDao())
        engine.put("*.example.com", "192.0.2.20", 443)
        engine.put("api.example.com", "192.0.2.10", 443)

        val exact = ResolutionPipeline(engine).resolve("api.example.com", 443)
        val wildcard = ResolutionPipeline(engine).resolve("cdn.example.com", 443)

        assertEquals(ResolutionSource.MANUAL_EXACT, exact.source)
        assertEquals("192.0.2.10", exact.resolvedIp)
        assertEquals(ResolutionSource.MANUAL_WILDCARD, wildcard.source)
        assertEquals("192.0.2.20", wildcard.resolvedIp)
    }

    @Test
    fun wildcardRuleDoesNotMatchApexDomain() {
        val engine = HostOverrideEngine(FakeHostOverrideDao())
        engine.put("*.example.com", "192.0.2.20", 443)

        assertNotNull(engine.findWildcard("api.example.com", 443))
        assertNull(engine.findWildcard("example.com", 443))
    }

    @Test
    fun expiredAndDisabledMappingsAreNotUsed() {
        val dao = FakeHostOverrideDao()
        val engine = HostOverrideEngine(dao)
        val expiredId = dao.upsert(
            HostOverrideEntity(
                ruleKey = "expired-kni.invalid|443",
                hostname = "expired-kni.invalid",
                ipAddress = "192.0.2.30",
                port = 443,
                expiresAt = System.currentTimeMillis() - 1_000L,
            ),
        )
        val disabledId = engine.put("disabled-kni.invalid", "192.0.2.31", 443)
        assertTrue(engine.setEnabled(disabledId, false))

        assertNull(engine.findExact("expired-kni.invalid", 443))
        assertNull(engine.findExact("disabled-kni.invalid", 443))
        assertTrue(engine.setEnabled(expiredId, true))
        assertNull(engine.findExact("expired-kni.invalid", 443))
    }

    @Test
    fun favoriteAndEnableControlsPersistOnTheRule() {
        val engine = HostOverrideEngine(FakeHostOverrideDao())
        val id = engine.put("controls.example.com", "192.0.2.40", 443)

        assertTrue(engine.setFavorite(id, true))
        assertTrue(engine.setEnabled(id, false))

        val row = engine.findById(id)
        assertNotNull(row)
        assertTrue(row!!.favorite)
        assertFalse(row.enabled)
    }

    @Test
    fun outboundManagerFallsBackToBackupIpWhenPreferredIpRefusesConnection() {
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val upstream = ServerSocket(0, 1, loopback)
        val accepted = CountDownLatch(1)
        val serverThread = Thread {
            try {
                upstream.accept().use { accepted.countDown() }
            } finally {
                upstream.close()
            }
        }.apply { isDaemon = true; start() }

        val engine = HostOverrideEngine(FakeHostOverrideDao())
        engine.put(
            hostnameInput = "failover-kni.invalid",
            ipAddressInput = "127.0.0.2",
            port = upstream.localPort,
            backupIpsInput = listOf("127.0.0.1"),
        )
        val manager = DefaultOutboundConnectionManager(
            ResolutionPipeline(engine),
            connectTimeoutMs = 2_000,
            readTimeoutMs = 1_000,
        )

        val opened = manager.openSocket("failover-kni.invalid", upstream.localPort)
        try {
            assertEquals("127.0.0.1", opened.connectedIp)
            assertEquals(ResolutionSource.MANUAL_EXACT, opened.target.source)
        } finally {
            opened.socket.close()
            serverThread.join(1_000)
        }
        assertTrue("Backup IP was not connected", accepted.await(5, TimeUnit.SECONDS))
    }

    private class FakeHostOverrideDao : HostOverrideDao {
        private val rows = CopyOnWriteArrayList<HostOverrideEntity>()

        override fun upsert(entity: HostOverrideEntity): Long {
            val old = rows.firstOrNull { it.ruleKey == entity.ruleKey }
            val id = entity.id.takeIf { it > 0L } ?: old?.id ?: ((rows.maxOfOrNull { it.id } ?: 0L) + 1L)
            rows.removeIf { it.ruleKey == entity.ruleKey }
            rows += entity.copy(id = id)
            return id
        }

        override fun findByRuleKey(ruleKey: String): HostOverrideEntity? =
            rows.firstOrNull { it.ruleKey == ruleKey }

        override fun findById(id: Long): HostOverrideEntity? =
            rows.firstOrNull { it.id == id }

        override fun findEnabledExact(hostname: String, port: Int, now: Long): HostOverrideEntity? = rows
            .filter {
                it.enabled && it.hostname == hostname &&
                    (it.port == null || it.port == port) &&
                    (it.expiresAt?.let { expiry -> expiry > now } ?: true)
            }
            .sortedBy { if (it.port == port) 0 else 1 }
            .firstOrNull()

        override fun findEnabledWildcard(hostname: String, port: Int, now: Long): HostOverrideEntity? = rows
            .filter {
                it.enabled && it.hostname.startsWith("*.") &&
                    HostnameNormalizer.wildcardMatches(hostname, it.hostname) &&
                    (it.port == null || it.port == port) &&
                    (it.expiresAt?.let { expiry -> expiry > now } ?: true)
            }
            .sortedWith(
                compareByDescending<HostOverrideEntity> { it.hostname.length }
                    .thenBy { if (it.port == port) 0 else 1 },
            )
            .firstOrNull()

        override fun getAll(): List<HostOverrideEntity> = rows.toList()

        override fun setEnabled(id: Long, enabled: Boolean, now: Long): Int {
            val index = rows.indexOfFirst { it.id == id }
            if (index < 0) return 0
            rows[index] = rows[index].copy(enabled = enabled, updatedAt = now)
            return 1
        }

        override fun setFavorite(id: Long, favorite: Boolean, now: Long): Int {
            val index = rows.indexOfFirst { it.id == id }
            if (index < 0) return 0
            rows[index] = rows[index].copy(favorite = favorite, updatedAt = now)
            return 1
        }

        override fun deleteById(id: Long) {
            rows.removeIf { it.id == id }
        }
    }
}
