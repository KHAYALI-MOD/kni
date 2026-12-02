package com.khayali.kni.dns

import com.khayali.kni.db.DnsCacheDao
import com.khayali.kni.db.DnsCacheEntity
import com.khayali.kni.db.DnsHistoryDao
import com.khayali.kni.db.DnsHistoryEntity
import com.khayali.kni.db.DnsProfileDao
import com.khayali.kni.db.DnsProfileEntity
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun makeAResponse(query: ByteArray, ip: String, ttl: Int): ByteArray {
    val address = ip.split('.').map { it.toInt().toByte() }.toByteArray()
    val out = ByteArrayOutputStream()
    DataOutputStream(out).use { stream ->
        stream.writeShort(((query[0].toInt() and 0xff) shl 8) or (query[1].toInt() and 0xff))
        stream.writeShort(0x8180)
        stream.writeShort(1)
        stream.writeShort(1)
        stream.writeShort(0)
        stream.writeShort(0)
        stream.write(query.copyOfRange(12, query.size))
        stream.writeShort(0xc00c)
        stream.writeShort(DnsRecordType.A.code)
        stream.writeShort(1)
        stream.writeInt(ttl)
        stream.writeShort(address.size)
        stream.write(address)
    }
    return out.toByteArray()
}

class DnsResolverEngineTest {
    @Test
    fun successfulQueryIsCachedAndSecondQueryDoesNotUseTransport() {
        val profiles = FakeDnsProfileDao()
        val profileEngine = DnsProfileEngine(profiles)
        val primaryId = addProfile(profileEngine, "Primary", retries = 0)
        profileEngine.setPrimary(primaryId)
        val transport = FakeDnsTransport()
        val history = FakeDnsHistoryDao()
        val cache = FakeDnsCacheDao()
        val engine = DnsResolverEngine(profileEngine, profiles, history, cache, transport)

        val first = engine.query("example.com", DnsRecordType.A.code)
        val second = engine.query("example.com", DnsRecordType.A.code)

        assertEquals("192.0.2.10", first.answers.single().value)
        assertFalse(first.cacheHit)
        assertTrue(second.cacheHit)
        assertEquals(1, transport.calls.size)
        assertEquals(2, history.rows.size)
        assertTrue(history.rows.last().cacheHit)
    }

    @Test
    fun failingPrimaryFallsOverToEnabledBackupProfile() {
        val profiles = FakeDnsProfileDao()
        val profileEngine = DnsProfileEngine(profiles)
        val primaryId = addProfile(profileEngine, "Primary", retries = 0)
        val backupId = addProfile(profileEngine, "Backup", retries = 0)
        profileEngine.setPrimary(primaryId)
        profileEngine.setBackup(backupId)
        assertEquals(
            listOf("Primary", "Backup", "System DNS"),
            profileEngine.activeProfiles().map { it.name },
        )
        val transport = FakeDnsTransport(failNames = setOf("Primary"))
        val engine = DnsResolverEngine(
            profileEngine, profiles, FakeDnsHistoryDao(), FakeDnsCacheDao(), transport,
        )

        val result = engine.query("example.com", DnsRecordType.A.code, bypassCache = true)

        assertEquals("Backup", result.profileName)
        assertEquals(listOf("Primary", "Backup"), transport.calls)
        assertEquals("192.0.2.10", result.answers.single().value)
    }

    @Test
    fun strictPrimaryFailureDoesNotUseBackupOrSystemResolver() {
        val profiles = FakeDnsProfileDao()
        val profileEngine = DnsProfileEngine(profiles)
        val primaryId = addProfile(profileEngine, "Strict primary", retries = 0, strict = true)
        val backupId = addProfile(profileEngine, "Backup", retries = 0)
        profileEngine.setPrimary(primaryId)
        profileEngine.setBackup(backupId)
        val transport = FakeDnsTransport(failNames = setOf("Strict primary"))
        val engine = DnsResolverEngine(
            profileEngine, profiles, FakeDnsHistoryDao(), FakeDnsCacheDao(), transport,
        )

        val failure = runCatching {
            engine.query("example.com", DnsRecordType.A.code, bypassCache = true)
        }.exceptionOrNull()

        assertTrue(failure is DnsProtocolException)
        assertEquals(listOf("Strict primary"), transport.calls)
    }

    @Test
    fun configuredRetryRepeatsTheSameProfileBeforeFailover() {
        val profiles = FakeDnsProfileDao()
        val profileEngine = DnsProfileEngine(profiles)
        val primaryId = addProfile(profileEngine, "Primary retry", retries = 1)
        profileEngine.setPrimary(primaryId)
        val transport = FakeDnsTransport(failFirstCalls = 1)
        val engine = DnsResolverEngine(
            profileEngine, profiles, FakeDnsHistoryDao(), FakeDnsCacheDao(), transport,
        )

        val result = engine.query("example.com", DnsRecordType.A.code, bypassCache = true)

        assertTrue(result.successful)
        assertEquals(listOf("Primary retry", "Primary retry"), transport.calls)
    }

    @Test
    fun disablingFailoverPreventsTryingNextEnabledProfile() {
        val profiles = FakeDnsProfileDao()
        val profileEngine = DnsProfileEngine(profiles)
        val primaryId = addProfile(profileEngine, "No failover", retries = 0, failover = false)
        val backupId = addProfile(profileEngine, "Backup", retries = 0)
        profileEngine.setPrimary(primaryId)
        profileEngine.setBackup(backupId)
        val transport = FakeDnsTransport(failNames = setOf("No failover"))
        val engine = DnsResolverEngine(
            profileEngine, profiles, FakeDnsHistoryDao(), FakeDnsCacheDao(), transport,
        )

        assertTrue(runCatching {
            engine.query("example.com", DnsRecordType.A.code, bypassCache = true)
        }.isFailure)
        assertEquals(listOf("No failover"), transport.calls)
    }


    @Test
    fun switchingPrimaryDoesNotServeCacheFromPreviousResolver() {
        val profiles = FakeDnsProfileDao()
        val profileEngine = DnsProfileEngine(profiles)
        val firstId = addProfile(profileEngine, "First primary", retries = 0)
        val secondId = addProfile(profileEngine, "Second primary", retries = 0)
        profileEngine.setPrimary(firstId)
        val transport = FakeDnsTransport()
        val cache = FakeDnsCacheDao()
        val engine = DnsResolverEngine(
            profileEngine, profiles, FakeDnsHistoryDao(), cache, transport,
        )

        val first = engine.query("example.com", DnsRecordType.A.code)
        assertEquals(firstId, first.profileId)
        assertTrue(profileEngine.setPrimary(secondId))

        val second = engine.query("example.com", DnsRecordType.A.code)
        assertEquals(secondId, second.profileId)
        assertFalse(second.cacheHit)
        assertEquals(listOf("First primary", "Second primary"), transport.calls)
    }

    private fun addProfile(
        engine: DnsProfileEngine,
        name: String,
        retries: Int,
        strict: Boolean = false,
        failover: Boolean = true,
    ): Long = engine.save(
        name = name,
        protocol = DnsProfileProtocol.UDP,
        serverAddress = "192.0.2.53",
        port = 53,
        dohUrl = null,
        tlsHostname = null,
        bootstrapIps = "",
        timeoutMs = 500,
        retries = retries,
        failoverEnabled = failover,
        strictMode = strict,
        dnssecEnabled = false,
        enabled = true,
        notes = null,
    )

    private class FakeDnsTransport(
        private val failNames: Set<String> = emptySet(),
        private val failFirstCalls: Int = 0,
    ) : DnsTransport {
        val calls = CopyOnWriteArrayList<String>()
        private var failuresUsed = 0

        override fun query(profile: DnsProfileEntity, query: ByteArray): ByteArray {
            calls += profile.name
            if (profile.name in failNames || failuresUsed < failFirstCalls) {
                failuresUsed++
                throw IOException("Synthetic resolver failure for " + profile.name)
            }
            return makeAResponse(query, "192.0.2.10", 60)
        }
    }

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
        override fun getAll(): List<DnsProfileEntity> = rows.sortedBy { it.name }
        override fun getEnabledOrdered(): List<DnsProfileEntity> = rows
            .filter { it.enabled }
            .sortedWith(compareByDescending<DnsProfileEntity> { it.isPrimary }.thenByDescending { it.isBackup }.thenBy { it.id })

        override fun setEnabled(id: Long, enabled: Boolean, now: Long): Int = update(id) {
            it.copy(enabled = enabled, updatedAt = now)
        }

        override fun clearPrimary(now: Long): Int = updateAll(now) { it.copy(isPrimary = false, updatedAt = now) }
        override fun clearBackup(now: Long): Int = updateAll(now) { it.copy(isBackup = false, updatedAt = now) }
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

        private fun updateAll(
            now: Long,
            transform: (DnsProfileEntity) -> DnsProfileEntity,
        ): Int {
            var count = 0
            rows.indices.forEach { index ->
                val current = rows[index]
                val updated = transform(current)
                if (current != updated) {
                    rows[index] = updated
                    count++
                }
            }
            return count
        }
    }

    private class FakeDnsHistoryDao : DnsHistoryDao {
        val rows = CopyOnWriteArrayList<DnsHistoryEntity>()
        override fun insert(entity: DnsHistoryEntity): Long {
            rows += entity.copy(id = rows.size.toLong() + 1L)
            return rows.last().id
        }
        override fun latest(limit: Int): List<DnsHistoryEntity> = rows.toList().takeLast(limit).reversed()
        override fun trimTo(maxRows: Int) {
            while (rows.size > maxRows) rows.removeAt(0)
        }
        override fun clear() = rows.clear()
    }

    private class FakeDnsCacheDao : DnsCacheDao {
        private val entries = CopyOnWriteArrayList<DnsCacheEntity>()
        override fun upsert(entity: DnsCacheEntity) {
            entries.removeIf { it.queryName == entity.queryName && it.queryType == entity.queryType }
            entries += entity
        }
        override fun findFresh(name: String, type: Int, now: Long): DnsCacheEntity? =
            entries.firstOrNull { it.queryName == name && it.queryType == type && it.expiresAt > now }
        override fun deleteExpired(now: Long): Int {
            val before = entries.size
            entries.removeIf { it.expiresAt <= now }
            return before - entries.size
        }
        override fun clear(): Int {
            val before = entries.size
            entries.clear()
            return before
        }
        override fun countFresh(now: Long): Int = entries.count { it.expiresAt > now }
        override fun trimTo(maxRows: Int): Int {
            require(maxRows >= 0) { "Maximum cache row count cannot be negative" }
            val removeCount = (entries.size - maxRows).coerceAtLeast(0)
            if (removeCount == 0) return 0
            val oldest = entries
                .sortedWith(compareBy<DnsCacheEntity> { it.storedAt }.thenBy { it.queryName }.thenBy { it.queryType })
                .take(removeCount)
            entries.removeAll(oldest.toSet())
            return oldest.size
        }
    }


}
