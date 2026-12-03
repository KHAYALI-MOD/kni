package com.khayali.kni.dns

import com.khayali.kni.db.DnsProfileDao
import com.khayali.kni.db.DnsProfileEntity
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsProfileEngineTest {
    @Test
    fun seedsSystemPrimaryAndDisabledCloudflareGatewayProfiles() {
        val engine = DnsProfileEngine(FakeDnsProfileDao())
        val profiles = engine.list()

        val system = profiles.single { it.profileKey == DnsProfileEngine.SYSTEM_KEY }
        val dot = profiles.single { it.profileKey == DnsProfileEngine.CLOUDFLARE_DOT_KEY }
        val doh = profiles.single { it.profileKey == DnsProfileEngine.CLOUDFLARE_DOH_KEY }

        assertTrue(system.enabled)
        assertTrue(system.isPrimary)
        assertEquals(DnsProfileProtocol.SYSTEM.name, system.protocol)
        assertEquals("KHAYALI CLOUDFARE GATEWAY", dot.name)
        assertEquals("5sxvnrkmg5.cloudflare-gateway.com", dot.serverAddress)
        assertEquals(853, dot.port)
        assertFalse(dot.enabled)
        assertTrue(doh.dohUrl!!.endsWith("/dns-query"))
        assertFalse(doh.enabled)
    }

    @Test
    fun exactOnePrimaryAndOneBackupCanBeSelected() {
        val dao = FakeDnsProfileDao()
        val engine = DnsProfileEngine(dao)
        val system = engine.list().single { it.profileKey == DnsProfileEngine.SYSTEM_KEY }
        val customId = engine.save(
            name = "Local UDP",
            protocol = DnsProfileProtocol.UDP,
            serverAddress = "192.0.2.53",
            port = 53,
            dohUrl = null,
            tlsHostname = null,
            bootstrapIps = "",
            timeoutMs = 2000,
            retries = 1,
            failoverEnabled = true,
            strictMode = false,
            dnssecEnabled = false,
            enabled = true,
            notes = null,
        )

        assertTrue(engine.setPrimary(customId))
        assertTrue(engine.setBackup(system.id))
        val active = engine.activeProfiles()
        assertEquals(customId, active.first().id)
        assertTrue(active.first().isPrimary)
        assertEquals(system.id, active[1].id)
        assertTrue(active[1].isBackup)
    }

    @Test
    fun strictDohRequiresNumericBootstrapAndValidUrl() {
        val engine = DnsProfileEngine(FakeDnsProfileDao())
        val invalid = runCatching {
            engine.save(
                name = "Strict DoH",
                protocol = DnsProfileProtocol.DOH,
                serverAddress = null,
                port = 443,
                dohUrl = "https://resolver.example/dns-query",
                tlsHostname = "resolver.example",
                bootstrapIps = "",
                timeoutMs = 3000,
                retries = 1,
                failoverEnabled = false,
                strictMode = true,
                dnssecEnabled = false,
                enabled = true,
                notes = null,
            )
        }
        assertTrue(invalid.isFailure)

        val validId = engine.save(
            name = "Strict DoH",
            protocol = DnsProfileProtocol.DOH,
            serverAddress = null,
            port = 443,
            dohUrl = "https://resolver.example/dns-query",
            tlsHostname = "resolver.example",
            bootstrapIps = "192.0.2.53,2001:db8::53",
            timeoutMs = 3000,
            retries = 1,
            failoverEnabled = false,
            strictMode = true,
            dnssecEnabled = true,
            enabled = true,
            notes = null,
        )
        assertNotNull(engine.list().firstOrNull { it.id == validId })
    }

    @Test
    fun dotRequiresTlsHostnameAndNumericBootstrapEntries() {
        val engine = DnsProfileEngine(FakeDnsProfileDao())
        val invalidTls = runCatching {
            engine.save(
                name = "Bad DoT",
                protocol = DnsProfileProtocol.DOT,
                serverAddress = "192.0.2.53",
                port = 853,
                dohUrl = null,
                tlsHostname = null,
                bootstrapIps = "",
                timeoutMs = 3000,
                retries = 1,
                failoverEnabled = true,
                strictMode = false,
                dnssecEnabled = false,
                enabled = true,
                notes = null,
            )
        }
        assertTrue(invalidTls.isFailure)

        val invalidBootstrap = runCatching {
            engine.save(
                name = "Bad Bootstrap",
                protocol = DnsProfileProtocol.DOT,
                serverAddress = "resolver.example",
                port = 853,
                dohUrl = null,
                tlsHostname = "resolver.example",
                bootstrapIps = "not-an-ip",
                timeoutMs = 3000,
                retries = 1,
                failoverEnabled = true,
                strictMode = false,
                dnssecEnabled = false,
                enabled = true,
                notes = null,
            )
        }
        assertTrue(invalidBootstrap.isFailure)
    }

    @Test
    fun duplicateIsDisabledAndBuiltInsCannotBeDeleted() {
        val engine = DnsProfileEngine(FakeDnsProfileDao())
        val builtIn = engine.list().single { it.profileKey == DnsProfileEngine.CLOUDFLARE_DOT_KEY }
        assertTrue(runCatching { engine.delete(builtIn.id) }.isFailure)

        val duplicateId = engine.duplicate(builtIn.id)
        val duplicate = engine.findForTest(duplicateId)
        assertNotNull(duplicate)
        assertFalse(duplicate!!.builtIn)
        assertFalse(duplicate.enabled)
        assertFalse(duplicate.isPrimary)
        assertFalse(duplicate.isBackup)
    }

    private fun DnsProfileEngine.findForTest(id: Long): DnsProfileEntity? =
        list().firstOrNull { it.id == id }

    private class FakeDnsProfileDao : DnsProfileDao {
        private val rows = CopyOnWriteArrayList<DnsProfileEntity>()

        override fun upsert(profile: DnsProfileEntity): Long {
            val old = rows.firstOrNull { it.profileKey == profile.profileKey }
            val id = profile.id.takeIf { it > 0L } ?: old?.id ?: ((rows.maxOfOrNull { it.id } ?: 0L) + 1L)
            rows.removeIf { it.profileKey == profile.profileKey }
            rows += profile.copy(id = id)
            return id
        }

        override fun findById(id: Long): DnsProfileEntity? = rows.firstOrNull { it.id == id }

        override fun findByKey(key: String): DnsProfileEntity? = rows.firstOrNull { it.profileKey == key }

        override fun getAll(): List<DnsProfileEntity> = rows
            .sortedWith(
                compareByDescending<DnsProfileEntity> { it.favoriteOrderPrimary() }
                    .thenByDescending { it.isBackup }
                    .thenByDescending { it.enabled }
                    .thenBy { it.name.lowercase() },
            )

        override fun getEnabledOrdered(): List<DnsProfileEntity> = getAll()
            .filter { it.enabled }
            .sortedWith(
                compareByDescending<DnsProfileEntity> { it.isPrimary }
                    .thenByDescending { it.isBackup }
                    .thenBy { it.id },
            )

        override fun setEnabled(id: Long, enabled: Boolean, now: Long): Int = update(id) {
            it.copy(enabled = enabled, updatedAt = now)
        }

        override fun clearPrimary(now: Long): Int {
            var changed = 0
            rows.indices.forEach { index ->
                val row = rows[index]
                if (row.isPrimary) {
                    rows[index] = row.copy(isPrimary = false, updatedAt = now)
                    changed++
                }
            }
            return changed
        }

        override fun clearBackup(now: Long): Int {
            var changed = 0
            rows.indices.forEach { index ->
                val row = rows[index]
                if (row.isBackup) {
                    rows[index] = row.copy(isBackup = false, updatedAt = now)
                    changed++
                }
            }
            return changed
        }

        override fun promotePrimary(id: Long, now: Long): Int = update(id) {
            it.copy(isPrimary = true, isBackup = false, enabled = true, updatedAt = now)
        }

        override fun promoteBackup(id: Long, now: Long): Int = update(id) {
            it.copy(isBackup = true, isPrimary = false, enabled = true, updatedAt = now)
        }

        override fun updateTestStatus(id: Long, status: String, error: String?, now: Long): Int = update(id) {
            it.copy(lastStatus = status, lastError = error, lastTestAt = now, updatedAt = now)
        }

        override fun deleteUserProfile(id: Long): Int {
            val before = rows.size
            rows.removeIf { it.id == id && !it.builtIn }
            return before - rows.size
        }

        private fun update(id: Long, transform: (DnsProfileEntity) -> DnsProfileEntity): Int {
            val index = rows.indexOfFirst { it.id == id }
            if (index < 0) return 0
            rows[index] = transform(rows[index])
            return 1
        }

        private fun DnsProfileEntity.favoriteOrderPrimary(): Boolean = isPrimary
    }
}
