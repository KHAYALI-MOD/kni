package com.khayali.kni.dns

import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import com.khayali.kni.db.DnsCacheDao
import com.khayali.kni.db.DnsCacheEntity
import com.khayali.kni.db.DnsHistoryDao
import com.khayali.kni.db.DnsHistoryEntity
import com.khayali.kni.db.DnsProfileDao
import com.khayali.kni.db.DnsProfileEntity
import com.khayali.kni.net.IpValidator
import com.khayali.kni.net.ResolutionException
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * KNI-owned resolver. Resolution order is the enabled primary profile followed by
 * enabled backups. Android system DNS is an explicit profile, not an invisible
 * fallback when a profile is strict.
 */
class DnsResolverEngine(
    private val profileEngine: DnsProfileEngine,
    private val profileDao: DnsProfileDao,
    private val historyDao: DnsHistoryDao,
    private val cacheDao: DnsCacheDao,
    private val transport: DnsTransport = DnsWireTransport(),
    private val networkBinding: DnsNetworkBinding? = null,
) {
    fun query(
        queryName: String,
        queryType: Int,
        bypassCache: Boolean = false,
        forceProfileId: Long? = null,
    ): DnsQueryResult {
        val name = DnsWireCodec.normalizeQueryName(queryName)
        require(queryType in 1..65535) { "DNS query type must be between 1 and 65535" }
        val now = System.currentTimeMillis()
        val profiles = if (forceProfileId != null) {
            listOfNotNull(profileDao.findById(forceProfileId))
                .also { require(it.isNotEmpty()) { "Selected DNS profile was not found" } }
        } else {
            profileEngine.activeProfiles()
        }
        require(profiles.isNotEmpty()) { "No enabled DNS profile is configured" }

        // A cached response is valid only while its resolver profile is still the active primary.
        // This prevents silently serving entries after changing DNS profiles or Gateway settings.
        if (!bypassCache && forceProfileId == null) {
            val activePrimaryId = profiles.first().id
            cacheDao.findFresh(name, queryType, now)
                ?.takeIf { it.profileId == activePrimaryId }
                ?.let { cached ->
                    val result = cached.toResult(name, queryType)
                    recordHistory(result.copy(cacheHit = true, elapsedMs = 0))
                    cacheDao.deleteExpired(now)
                    return result.copy(cacheHit = true, elapsedMs = 0)
                }
        }

        var lastFailure: Throwable? = null
        for (profile in profiles) {
            val attempts = profile.retries.coerceIn(0, 5) + 1
            for (attempt in 0 until attempts) {
                val startedAt = System.nanoTime()
                try {
                    val response = executeProfile(profile, name, queryType)
                    if (response.responseCode != 0 && response.responseCode != 3) {
                        throw DnsProtocolException(
                            "${response.responseCodeName} from ${profile.name}",
                        )
                    }
                    val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                    val validation = dnssecStatus(profile, response.authenticatedData)
                    val result = DnsQueryResult(
                        queryName = name,
                        queryType = queryType,
                        responseCode = response.responseCode,
                        answers = response.answers,
                        ttlSeconds = response.minimumTtlSeconds,
                        profileId = profile.id,
                        profileName = profile.name,
                        resolverAddress = resolverAddress(profile),
                        transport = profile.protocol,
                        elapsedMs = elapsed,
                        cacheHit = false,
                        authenticatedData = response.authenticatedData,
                        validationStatus = validation,
                    )
                    recordHistory(result)
                    profileEngine.updateTestStatus(profile.id, "SUCCESS")
                    if (response.responseCode == 0 && response.minimumTtlSeconds != null &&
                        response.minimumTtlSeconds > 0
                    ) {
                        writeCache(result, response.minimumTtlSeconds)
                    }
                    return result
                } catch (error: Exception) {
                    lastFailure = error
                    val elapsed = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)
                    recordFailure(profile, name, queryType, elapsed, error)
                    profileEngine.updateTestStatus(profile.id, "FAILED", error.message)
                }
            }

            if (forceProfileId != null || profile.strictMode || !profile.failoverEnabled) {
                throw DnsProtocolException(
                    "DNS profile '${profile.name}' failed; strict/failover policy prevented using another resolver",
                    lastFailure,
                )
            }
        }
        throw DnsProtocolException("All enabled DNS profiles failed for $name", lastFailure)
    }

    fun resolveAddresses(hostname: String, port: Int): DnsResolution {
        require(port in 1..65535) { "Port must be between 1 and 65535" }
        val name = DnsWireCodec.normalizeQueryName(hostname)
        val aResult = runCatching { query(name, DnsRecordType.A.code) }
        val aaaaResult = runCatching { query(name, DnsRecordType.AAAA.code) }

        val addresses = (aResult.getOrNull()?.answers.orEmpty() +
            aaaaResult.getOrNull()?.answers.orEmpty())
            .filter { it.type == DnsRecordType.A.code || it.type == DnsRecordType.AAAA.code }
            .map { it.value }
            .filter(IpValidator::isValidIp)
            .distinct()

        if (addresses.isEmpty()) {
            val failure = aResult.exceptionOrNull() ?: aaaaResult.exceptionOrNull()
            throw ResolutionException("KNI DNS profiles returned no A/AAAA address for $name", failure)
        }

        val selected = listOfNotNull(aResult.getOrNull(), aaaaResult.getOrNull())
            .firstOrNull { it.answers.any { answer -> IpValidator.isValidIp(answer.value) } }
            ?: throw ResolutionException("KNI DNS returned no usable address for $name")

        val allSystem = listOfNotNull(aResult.getOrNull(), aaaaResult.getOrNull())
            .all { it.transport == DnsProfileProtocol.SYSTEM.name }
        return DnsResolution(
            hostname = name,
            addresses = addresses,
            source = if (allSystem) "SYSTEM_DNS" else "CUSTOM_DNS",
            profileId = selected.profileId,
            profileName = selected.profileName,
            resolverAddress = selected.resolverAddress,
            transport = selected.transport,
            reason = "Resolved by ${selected.profileName} using ${selected.transport}; ${addresses.size} address(es)",
        )
    }

    fun testProfile(profileId: Long): DnsQueryResult =
        query("example.com", DnsRecordType.A.code, bypassCache = true, forceProfileId = profileId)

    fun recentHistory(limit: Int = 100): List<DnsHistoryEntity> =
        historyDao.latest(limit.coerceIn(1, 2_000))

    fun clearHistory() = historyDao.clear()

    fun flushCache(): Int = cacheDao.clear()

    fun cacheSize(): Int = cacheDao.countFresh(System.currentTimeMillis())

    fun removeExpiredCache(): Int = cacheDao.deleteExpired(System.currentTimeMillis())

    private fun executeProfile(
        profile: DnsProfileEntity,
        name: String,
        type: Int,
    ): DnsWireResponse {
        val query = DnsWireCodec.createQuery(name, type, profile.dnssecEnabled)
        if (profile.protocol == DnsProfileProtocol.SYSTEM.name) {
            return queryAndroidSystem(query, name, type, profile.timeoutMs)
        }

        val responseBytes = transport.query(profile, query.bytes)
        var response = DnsWireCodec.parseResponse(responseBytes, query.id)
        if (response.truncated && profile.protocol == DnsProfileProtocol.UDP.name) {
            val tcpProfile = profile.copy(protocol = DnsProfileProtocol.TCP.name)
            val tcpBytes = transport.query(tcpProfile, query.bytes)
            response = DnsWireCodec.parseResponse(tcpBytes, query.id)
        }
        return response
    }

    private fun queryAndroidSystem(
        query: DnsWireQuery,
        name: String,
        type: Int,
        timeoutMs: Int,
    ): DnsWireResponse {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val answer = AtomicReference<ByteArray?>()
            val failure = AtomicReference<Throwable?>()
            val latch = CountDownLatch(1)
            val cancellation = CancellationSignal()
            val callbackExecutor = Executor { command ->
                Thread(command, "KNI-SystemDnsCallback").apply { isDaemon = true }.start()
            }
            val queryNetwork = networkBinding?.currentNetwork()
            DnsResolver.getInstance().rawQuery(
                queryNetwork,
                query.bytes,
                DnsResolver.FLAG_NO_CACHE_LOOKUP or DnsResolver.FLAG_NO_CACHE_STORE,
                callbackExecutor,
                cancellation,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(answerBytes: ByteArray, rcode: Int) {
                        answer.set(answerBytes)
                        latch.countDown()
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        failure.set(error)
                        latch.countDown()
                    }
                },
            )
            if (!latch.await(timeoutMs.toLong(), TimeUnit.MILLISECONDS)) {
                cancellation.cancel()
                throw SocketTimeoutException("Android system DNS timed out for $name")
            }
            failure.get()?.let { throw DnsProtocolException("Android system DNS failed for $name", it) }
            return DnsWireCodec.parseResponse(
                answer.get() ?: throw DnsProtocolException("Android system DNS returned an empty response"),
                query.id,
            )
        }

        if (type != DnsRecordType.A.code && type != DnsRecordType.AAAA.code) {
            throw DnsProtocolException("Generic System DNS queries require Android 10/API 29 or later")
        }
        val addresses = try {
            val network = networkBinding?.currentNetwork()
            network?.getAllByName(name)?.toList() ?: InetAddress.getAllByName(name).toList()
        } catch (error: Exception) {
            throw DnsProtocolException("Android system resolver could not resolve $name", error)
        }
        val answers = addresses.mapNotNull { address ->
            val ip = address.hostAddress.substringBefore('%')
            val isV4 = address.address.size == 4
            val isV6 = address.address.size == 16
            when {
                type == DnsRecordType.A.code && isV4 ->
                    DnsResourceRecord(name, DnsRecordType.A.code, 0, ip)
                type == DnsRecordType.AAAA.code && isV6 ->
                    DnsResourceRecord(name, DnsRecordType.AAAA.code, 0, ip)
                else -> null
            }
        }
        return DnsWireResponse(
            id = query.id,
            responseCode = 0,
            truncated = false,
            authoritative = false,
            recursionAvailable = true,
            authenticatedData = false,
            answers = answers,
            minimumTtlSeconds = null,
        )
    }

    private fun dnssecStatus(profile: DnsProfileEntity, authenticatedData: Boolean): String =
        when {
            !profile.dnssecEnabled -> "DNSSEC_NOT_REQUESTED"
            authenticatedData -> "AD_BIT_SET_NOT_CRYPTOGRAPHICALLY_VALIDATED"
            else -> "DO_REQUESTED_AD_NOT_SET"
        }

    private fun resolverAddress(profile: DnsProfileEntity): String =
        if (profile.protocol == DnsProfileProtocol.SYSTEM.name) {
            "Android System DNS"
        } else if (profile.protocol == DnsProfileProtocol.DOH.name) {
            profile.dohUrl.orEmpty()
        } else {
            profile.serverAddress.orEmpty()
        }

    private fun writeCache(result: DnsQueryResult, ttlSeconds: Long) {
        val now = System.currentTimeMillis()
        val safeTtl = ttlSeconds.coerceAtMost(MAX_CACHE_TTL_SECONDS)
        if (safeTtl <= 0) return
        cacheDao.upsert(
            DnsCacheEntity(
                queryName = result.queryName,
                queryType = result.queryType,
                responseCode = result.responseCode,
                answersText = encodeAnswers(result.answers),
                ttlSeconds = safeTtl,
                profileId = result.profileId,
                profileName = result.profileName,
                resolverAddress = result.resolverAddress,
                transport = result.transport,
                validationStatus = result.validationStatus,
                storedAt = now,
                expiresAt = now + safeTtl * 1_000L,
            ),
        )
        cacheDao.trimTo(MAX_CACHE_ROWS)
    }

    private fun recordHistory(result: DnsQueryResult) {
        historyDao.insert(
            DnsHistoryEntity(
                queryName = result.queryName,
                queryType = result.queryType,
                responseCode = result.responseCode,
                responseText = result.formattedAnswers(),
                ttlSeconds = result.ttlSeconds,
                profileId = result.profileId,
                profileName = result.profileName,
                resolverAddress = result.resolverAddress,
                transport = result.transport,
                elapsedMs = result.elapsedMs,
                cacheHit = result.cacheHit,
                validationStatus = result.validationStatus,
            ),
        )
        historyDao.trimTo(MAX_HISTORY_ROWS)
    }

    private fun recordFailure(
        profile: DnsProfileEntity,
        name: String,
        type: Int,
        elapsedMs: Long,
        error: Exception,
    ) {
        historyDao.insert(
            DnsHistoryEntity(
                queryName = name,
                queryType = type,
                responseCode = null,
                responseText = "",
                ttlSeconds = null,
                profileId = profile.id,
                profileName = profile.name,
                resolverAddress = resolverAddress(profile),
                transport = profile.protocol,
                elapsedMs = elapsedMs,
                cacheHit = false,
                validationStatus = if (profile.dnssecEnabled) "DNSSEC_REQUESTED" else "DNSSEC_NOT_REQUESTED",
                failureReason = error.message ?: error.javaClass.simpleName,
            ),
        )
        historyDao.trimTo(MAX_HISTORY_ROWS)
    }

    private fun encodeAnswers(records: List<DnsResourceRecord>): String =
        records.joinToString("\n") { record ->
            listOf(
                base64(record.name),
                record.type.toString(),
                record.ttlSeconds.toString(),
                base64(record.value),
            ).joinToString("\t")
        }

    private fun decodeAnswers(value: String): List<DnsResourceRecord> =
        value.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
            val fields = line.split('\t')
            if (fields.size != 4) return@mapNotNull null
            runCatching {
                DnsResourceRecord(
                    name = unbase64(fields[0]),
                    type = fields[1].toInt(),
                    ttlSeconds = fields[2].toLong(),
                    value = unbase64(fields[3]),
                )
            }.getOrNull()
        }.toList()

    private fun base64(value: String): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(value.toByteArray(Charsets.UTF_8))

    private fun unbase64(value: String): String =
        String(Base64.getUrlDecoder().decode(value), Charsets.UTF_8)

    private fun com.khayali.kni.db.DnsCacheEntity.toResult(name: String, type: Int) = DnsQueryResult(
        queryName = name,
        queryType = type,
        responseCode = responseCode,
        answers = decodeAnswers(answersText),
        ttlSeconds = ttlSeconds,
        profileId = profileId,
        profileName = profileName,
        resolverAddress = resolverAddress,
        transport = transport,
        elapsedMs = 0,
        cacheHit = true,
        authenticatedData = validationStatus.contains("AD_BIT_SET"),
        validationStatus = validationStatus,
    )

    companion object {
        const val MAX_HISTORY_ROWS = 10_000
        const val MAX_CACHE_ROWS = 5_000
        const val MAX_CACHE_TTL_SECONDS = 86_400L
    }
}

data class DnsResolution(
    val hostname: String,
    val addresses: List<String>,
    val source: String,
    val profileId: Long?,
    val profileName: String,
    val resolverAddress: String,
    val transport: String,
    val reason: String,
)
