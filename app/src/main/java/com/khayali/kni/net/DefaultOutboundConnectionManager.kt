package com.khayali.kni.net

import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/** Opens the socket to a numeric IP returned by ResolutionPipeline; no second hostname lookup. */
class DefaultOutboundConnectionManager(
    private val pipeline: ResolutionPipeline,
    private val connectTimeoutMs: Int = 10_000,
    private val readTimeoutMs: Int = 120_000,
) {
    fun resolve(hostname: String, port: Int): ResolvedTarget = pipeline.resolve(hostname, port)

    fun openSocket(hostname: String, port: Int): OpenedConnection = openSocket(resolve(hostname, port))

    fun openSocket(target: ResolvedTarget): OpenedConnection {
        val candidates = target.allIps.ifEmpty { listOf(target.resolvedIp) }
        val failures = mutableListOf<Throwable>()
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(connectTimeoutMs.toLong())

        for ((index, candidate) in candidates.withIndex()) {
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (remainingMs <= 0) break

            val remainingCandidates = candidates.size - index
            val attemptTimeout = (remainingMs / remainingCandidates).coerceAtLeast(1)
                .coerceAtMost(connectTimeoutMs.toLong()).toInt()
            val socket = Socket()
            try {
                // parseNumeric accepts only literal IPv4/IPv6, so InetSocketAddress cannot trigger DNS.
                val numericAddress = IpValidator.parseNumeric(candidate)
                socket.tcpNoDelay = true
                socket.connect(InetSocketAddress(numericAddress, target.port), attemptTimeout)
                socket.soTimeout = readTimeoutMs
                val actualIp = numericAddress.hostAddress.substringBefore('%')
                return OpenedConnection(target.copy(resolvedIp = actualIp), actualIp, socket)
            } catch (error: Exception) {
                failures += error
                runCatching { socket.close() }
            }
        }
        throw UpstreamConnectException(target.originalHostname, target.port, failures)
    }
}
