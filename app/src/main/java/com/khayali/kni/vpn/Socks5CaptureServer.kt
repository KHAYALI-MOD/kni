package com.khayali.kni.vpn

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import com.khayali.kni.net.IpValidator
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class Socks5Upstream(
    val socket: Socket,
    val connectedIp: String?,
    val resolutionSource: String?,
)

data class Socks5UdpTarget(
    val originalHost: String,
    val port: Int,
    val ip: String,
    val resolutionSource: String?,
)

data class CapturedFlow(
    val transport: String,
    val hostname: String,
    val port: Int,
    val connectedIp: String?,
    val resolutionSource: String?,
    val startedAt: Long,
    val durationMs: Long,
    val bytesUploaded: Long,
    val bytesDownloaded: Long,
    val requestPreview: ByteArray?,
    val responsePreview: ByteArray?,
    val error: String?,
)

fun interface Socks5TcpConnector {
    fun connect(host: String, port: Int): Socks5Upstream
}

fun interface Socks5UdpResolver {
    fun resolve(host: String, port: Int): Socks5UdpTarget
}

fun interface Socks5DatagramProtector {
    fun protect(socket: DatagramSocket): Boolean
}

fun interface Socks5TrafficSink {
    fun record(flow: CapturedFlow)
}

fun interface Socks5ServerErrorSink {
    fun report(error: Throwable)
}

/**
 * A bounded local SOCKS5 server shared by VPN Capture and explicit Proxy Mode clients.
 *
 * It records L4 TCP streams and UDP datagram flows. It does not produce raw
 * packet PCAP: HEV consumes the TUN fd and the relay receives reconstructed flows.
 */
class Socks5CaptureServer(
    private val tcpConnector: Socks5TcpConnector,
    private val udpResolver: Socks5UdpResolver,
    private val datagramProtector: Socks5DatagramProtector,
    private val trafficSink: Socks5TrafficSink,
    private val serverErrorSink: Socks5ServerErrorSink = Socks5ServerErrorSink { },
    private val maxConcurrentSessions: Int = 48,
    private val previewLimitBytes: Int = 8 * 1024,
    private val idleTimeoutMs: Int = 120_000,
    private val listenPort: Int = 0,
) : Closeable {
    private val running = AtomicBoolean(false)
    private val permits = Semaphore(maxConcurrentSessions)
    private val activeSockets = ConcurrentHashMap.newKeySet<Socket>()
    private val handlers = ThreadPoolExecutor(
        2,
        12,
        30,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(128),
        ThreadPoolExecutor.AbortPolicy(),
    )

    @Volatile private var listener: ServerSocket? = null
    @Volatile private var acceptThread: Thread? = null

    val port: Int
        get() = listener?.localPort ?: throw IllegalStateException("SOCKS5 server is not started")

    fun isRunning(): Boolean = running.get()

    @Synchronized
    fun start() {
        require(listenPort in 0..65535) { "SOCKS5 listen port must be between 0 and 65535" }
        check(running.compareAndSet(false, true)) { "SOCKS5 server is already running" }
        val server = ServerSocket()
        try {
            server.reuseAddress = true
            server.bind(InetSocketAddress(LOOPBACK, listenPort), 64)
            listener = server
            acceptThread = Thread({ acceptLoop(server) }, "KNI-SOCKS5-Accept").apply {
                isDaemon = true
                start()
            }
        } catch (error: Exception) {
            running.set(false)
            runCatching { server.close() }
            throw error
        }
    }

    private fun acceptLoop(server: ServerSocket) {
        while (running.get()) {
            val client = try {
                server.accept()
            } catch (error: SocketException) {
                if (running.get()) reportServerError(error)
                break
            } catch (error: IOException) {
                if (running.get()) reportServerError(error)
                continue
            }

            if (!permits.tryAcquire()) {
                runCatching { client.close() }
                continue
            }
            client.tcpNoDelay = true
            activeSockets.add(client)
            try {
                handlers.execute {
                    try {
                        handleClient(client)
                    } finally {
                        activeSockets.remove(client)
                        permits.release()
                        runCatching { client.close() }
                    }
                }
            } catch (_: RejectedExecutionException) {
                activeSockets.remove(client)
                permits.release()
                runCatching { client.close() }
            }
        }
    }

    private fun handleClient(client: Socket) {
        val input = DataInputStream(client.getInputStream())
        val output = DataOutputStream(client.getOutputStream())
        try {
            client.soTimeout = HANDSHAKE_TIMEOUT_MS
            if (!negotiateNoAuth(input, output)) return

            val version = input.readUnsignedByte()
            val command = input.readUnsignedByte()
            val reserved = input.readUnsignedByte()
            val addressType = input.readUnsignedByte()
            if (version != Socks5Codec.VERSION || reserved != 0) {
                Socks5Codec.writeReply(output, Socks5Codec.REPLY_GENERAL_FAILURE)
                return
            }

            val destination = try {
                Socks5Codec.readDestination(
                    input,
                    addressType,
                    allowZeroPort = command == Socks5Codec.COMMAND_UDP_ASSOCIATE,
                )
            } catch (error: Socks5Codec.UnsupportedAddressTypeException) {
                Socks5Codec.writeReply(output, Socks5Codec.REPLY_ADDRESS_TYPE_NOT_SUPPORTED)
                return
            }

            when (command) {
                Socks5Codec.COMMAND_CONNECT -> handleConnect(client, input, output, destination)
                Socks5Codec.COMMAND_UDP_ASSOCIATE -> handleUdpAssociate(client, input, output)
                else -> Socks5Codec.writeReply(output, Socks5Codec.REPLY_COMMAND_NOT_SUPPORTED)
            }
        } catch (_: EOFException) {
            // A client may close while the SOCKS5 greeting is in progress.
        } catch (_: SocketTimeoutException) {
            // Handshake timeout: close the incomplete session.
        } catch (error: Exception) {
            if (running.get()) reportServerError(error)
        }
    }

    private fun negotiateNoAuth(input: DataInputStream, output: DataOutputStream): Boolean {
        if (input.readUnsignedByte() != Socks5Codec.VERSION) {
            output.write(byteArrayOf(Socks5Codec.VERSION.toByte(), Socks5Codec.METHOD_UNACCEPTABLE.toByte()))
            output.flush()
            return false
        }
        val methodCount = input.readUnsignedByte()
        if (methodCount == 0) {
            output.write(byteArrayOf(Socks5Codec.VERSION.toByte(), Socks5Codec.METHOD_UNACCEPTABLE.toByte()))
            output.flush()
            return false
        }
        val methods = ByteArray(methodCount)
        input.readFully(methods)
        if (methods.none { (it.toInt() and 0xff) == Socks5Codec.METHOD_NO_AUTH }) {
            output.write(byteArrayOf(Socks5Codec.VERSION.toByte(), Socks5Codec.METHOD_UNACCEPTABLE.toByte()))
            output.flush()
            return false
        }
        output.write(byteArrayOf(Socks5Codec.VERSION.toByte(), Socks5Codec.METHOD_NO_AUTH.toByte()))
        output.flush()
        return true
    }

    private fun handleConnect(
        client: Socket,
        clientInput: DataInputStream,
        clientOutput: DataOutputStream,
        destination: Socks5Destination,
    ) {
        val startedAt = System.currentTimeMillis()
        val uploaded = AtomicLong(0)
        val downloaded = AtomicLong(0)
        val requestPreview = BytePreview(previewLimitBytes)
        val responsePreview = BytePreview(previewLimitBytes)
        val failure = AtomicReference<String?>(null)
        var upstream: Socks5Upstream? = null

        try {
            val openedUpstream = try {
                tcpConnector.connect(destination.host, destination.port)
            } catch (error: Exception) {
                Socks5Codec.writeReply(clientOutput, mapConnectFailure(error))
                failure.set(error.message ?: error.javaClass.simpleName)
                return
            }
            upstream = openedUpstream
            activeSockets.add(openedUpstream.socket)
            client.soTimeout = idleTimeoutMs
            openedUpstream.socket.soTimeout = idleTimeoutMs
            Socks5Codec.writeReply(clientOutput, Socks5Codec.REPLY_SUCCEEDED)

            val responseDone = CountDownLatch(1)
            val remote = openedUpstream.socket
            val responseThread = Thread({
                try {
                    copyStream(remote.getInputStream(), client.getOutputStream(), downloaded, responsePreview)
                } catch (error: Exception) {
                    failure.compareAndSet(null, error.message ?: error.javaClass.simpleName)
                } finally {
                    runCatching { client.close() }
                    responseDone.countDown()
                }
            }, "KNI-SOCKS5-Downstream")
            responseThread.isDaemon = true
            responseThread.start()

            try {
                copyStream(clientInput, remote.getOutputStream(), uploaded, requestPreview)
            } catch (error: Exception) {
                failure.compareAndSet(null, error.message ?: error.javaClass.simpleName)
            } finally {
                runCatching { remote.shutdownOutput() }
            }

            if (!responseDone.await(idleTimeoutMs.toLong(), TimeUnit.MILLISECONDS)) {
                failure.compareAndSet(null, "Upstream response stream timed out")
                runCatching { remote.close() }
                runCatching { client.close() }
            }
            responseThread.join(1_000)
        } catch (error: Exception) {
            failure.compareAndSet(null, error.message ?: error.javaClass.simpleName)
        } finally {
            upstream?.let {
                activeSockets.remove(it.socket)
                runCatching { it.socket.close() }
            }
            recordFlow(
                CapturedFlow(
                    transport = "TCP",
                    hostname = destination.host,
                    port = destination.port,
                    connectedIp = upstream?.connectedIp,
                    resolutionSource = upstream?.resolutionSource,
                    startedAt = startedAt,
                    durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
                    bytesUploaded = uploaded.get(),
                    bytesDownloaded = downloaded.get(),
                    requestPreview = requestPreview.snapshot(),
                    responsePreview = responsePreview.snapshot(),
                    error = failure.get(),
                ),
            )
        }
    }

    private fun handleUdpAssociate(
        client: Socket,
        input: DataInputStream,
        output: DataOutputStream,
    ) {
        // Keep HEV's local SOCKS datagrams on loopback. A separate protected
        // socket carries all external UDP datagrams through the physical underlay.
        val relay = DatagramSocket(null)
        val upstream = DatagramSocket(null)
        val associationRunning = AtomicBoolean(true)
        val clientEndpoint = AtomicReference<InetSocketAddress?>(null)
        val flowsByEndpoint = ConcurrentHashMap<String, MutableUdpFlow>()
        var localReceiver: Thread? = null
        var remoteReceiver: Thread? = null

        try {
            relay.reuseAddress = false
            relay.bind(InetSocketAddress(LOOPBACK, 0))
            relay.soTimeout = UDP_POLL_TIMEOUT_MS
            Socks5Codec.writeUdpAssociateReply(output, relay.localPort)
            client.soTimeout = UDP_POLL_TIMEOUT_MS

            if (!datagramProtector.protect(upstream)) {
                throw IOException("VpnService.protect rejected the UDP upstream socket")
            }
            upstream.bind(InetSocketAddress(0))
            upstream.soTimeout = UDP_POLL_TIMEOUT_MS

            localReceiver = Thread({
                val buffer = ByteArray(MAX_UDP_PACKET_BYTES)
                while (associationRunning.get()) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        relay.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: SocketException) {
                        break
                    } catch (error: IOException) {
                        if (associationRunning.get()) reportServerError(error)
                        break
                    }

                    val sourceAddress = packet.address ?: continue
                    // This socket is loopback-only and pins its first SOCKS UDP client endpoint.
                    if (sourceAddress != client.inetAddress) continue
                    val source = InetSocketAddress(sourceAddress, packet.port)
                    val knownEndpoint = clientEndpoint.get()
                    if (knownEndpoint == null) {
                        if (!clientEndpoint.compareAndSet(null, source)) continue
                    } else if (knownEndpoint != source) {
                        continue
                    }

                    val message = try {
                        Socks5Codec.parseUdpPacket(packet.data, packet.length)
                    } catch (_: IOException) {
                        continue
                    }
                    val resolved = try {
                        udpResolver.resolve(message.destination.host, message.destination.port)
                    } catch (error: Exception) {
                        reportServerError(error)
                        continue
                    }
                    val numericAddress = try {
                        IpValidator.parseNumeric(resolved.ip)
                    } catch (error: Exception) {
                        reportServerError(error)
                        continue
                    }
                    val key = endpointKey(numericAddress.hostAddress, resolved.port)
                    var flow = flowsByEndpoint[key]
                    if (flow == null) {
                        if (flowsByEndpoint.size >= MAX_UDP_FLOWS_PER_ASSOCIATION) continue
                        val created = MutableUdpFlow(resolved, previewLimitBytes)
                        flow = flowsByEndpoint.putIfAbsent(key, created) ?: created
                    }
                    val selectedFlow = flow ?: continue

                    try {
                        upstream.send(
                            DatagramPacket(
                                message.payload,
                                message.payload.size,
                                numericAddress,
                                resolved.port,
                            ),
                        )
                        selectedFlow.addUpload(message.payload)
                    } catch (error: Exception) {
                        selectedFlow.setError(error.message ?: error.javaClass.simpleName)
                    }
                }
            }, "KNI-SOCKS5-UDP-Local").apply {
                isDaemon = true
                start()
            }

            remoteReceiver = Thread({
                val buffer = ByteArray(MAX_UDP_PACKET_BYTES)
                while (associationRunning.get()) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        upstream.receive(packet)
                    } catch (_: SocketTimeoutException) {
                        continue
                    } catch (_: SocketException) {
                        break
                    } catch (error: IOException) {
                        if (associationRunning.get()) reportServerError(error)
                        break
                    }

                    val sourceAddress = packet.address ?: continue
                    val key = endpointKey(sourceAddress.hostAddress, packet.port)
                    val flow = flowsByEndpoint[key] ?: continue
                    val payload = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                    flow.addDownload(payload)
                    val destination = clientEndpoint.get() ?: continue
                    val framed = Socks5Codec.encodeUdpPacket(
                        sourceAddress.hostAddress.substringBefore('%'),
                        packet.port,
                        payload,
                    )
                    runCatching {
                        relay.send(DatagramPacket(framed, framed.size, destination))
                    }.onFailure {
                        flow.setError(it.message ?: it.javaClass.simpleName)
                    }
                }
            }, "KNI-SOCKS5-UDP-Remote").apply {
                isDaemon = true
                start()
            }

            // RFC 1928 keeps the TCP control channel open for the UDP association lifetime.
            while (associationRunning.get() && !client.isClosed) {
                try {
                    if (input.read() < 0) break
                    // Application data is invalid on the UDP ASSOCIATE control channel.
                    break
                } catch (_: SocketTimeoutException) {
                    // Poll so the relay can observe association closure.
                }
            }
        } finally {
            associationRunning.set(false)
            runCatching { relay.close() }
            runCatching { upstream.close() }
            localReceiver?.let { runCatching { it.join(1_000) } }
            remoteReceiver?.let { runCatching { it.join(1_000) } }
            flowsByEndpoint.values.forEach { recordFlow(it.toCapturedFlow()) }
        }
    }

    private fun copyStream(
        input: java.io.InputStream,
        output: java.io.OutputStream,
        counter: AtomicLong,
        preview: BytePreview,
    ) {
        val buffer = ByteArray(STREAM_BUFFER_BYTES)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return
            if (count == 0) continue
            output.write(buffer, 0, count)
            output.flush()
            counter.addAndGet(count.toLong())
            preview.append(buffer, 0, count)
        }
    }

    private fun mapConnectFailure(error: Exception): Int = when (error) {
        is java.net.ConnectException -> Socks5Codec.REPLY_CONNECTION_REFUSED
        is java.net.NoRouteToHostException -> Socks5Codec.REPLY_NETWORK_UNREACHABLE
        is java.net.UnknownHostException -> Socks5Codec.REPLY_HOST_UNREACHABLE
        is SocketTimeoutException -> Socks5Codec.REPLY_HOST_UNREACHABLE
        else -> Socks5Codec.REPLY_GENERAL_FAILURE
    }

    private fun endpointKey(host: String, port: Int): String =
        "${host.substringBefore('%').lowercase()}:$port"

    private fun recordFlow(flow: CapturedFlow) {
        runCatching { trafficSink.record(flow) }
            .onFailure(::reportServerError)
    }

    private fun reportServerError(error: Throwable) {
        runCatching { serverErrorSink.report(error) }
    }

    override fun close() {
        if (!running.compareAndSet(true, false)) return
        runCatching { listener?.close() }
        activeSockets.forEach { socket -> runCatching { socket.close() } }
        acceptThread?.join(1_000)
        handlers.shutdownNow()
        listener = null
        acceptThread = null
    }

    private class BytePreview(private val limit: Int) {
        private val bytes = java.io.ByteArrayOutputStream(limit)

        @Synchronized
        fun append(source: ByteArray, offset: Int, length: Int) {
            val remaining = limit - bytes.size()
            if (remaining <= 0) return
            bytes.write(source, offset, minOf(remaining, length))
        }

        @Synchronized
        fun snapshot(): ByteArray? = bytes.toByteArray().takeIf { it.isNotEmpty() }
    }

    private class MutableUdpFlow(
        val target: Socks5UdpTarget,
        previewLimit: Int,
    ) {
        private val startedAt = System.currentTimeMillis()
        private val uploaded = AtomicLong(0)
        private val downloaded = AtomicLong(0)
        private val requestPreview = BytePreview(previewLimit)
        private val responsePreview = BytePreview(previewLimit)
        private val error = AtomicReference<String?>(null)

        fun addUpload(payload: ByteArray) {
            uploaded.addAndGet(payload.size.toLong())
            requestPreview.append(payload, 0, payload.size)
        }

        fun addDownload(payload: ByteArray) {
            downloaded.addAndGet(payload.size.toLong())
            responsePreview.append(payload, 0, payload.size)
        }

        fun setError(value: String) {
            error.compareAndSet(null, value)
        }

        fun toCapturedFlow(): CapturedFlow = CapturedFlow(
            transport = "UDP",
            hostname = target.originalHost,
            port = target.port,
            connectedIp = target.ip,
            resolutionSource = target.resolutionSource,
            startedAt = startedAt,
            durationMs = (System.currentTimeMillis() - startedAt).coerceAtLeast(0),
            bytesUploaded = uploaded.get(),
            bytesDownloaded = downloaded.get(),
            requestPreview = requestPreview.snapshot(),
            responsePreview = responsePreview.snapshot(),
            error = error.get(),
        )
    }

    companion object {
        private val LOOPBACK = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        private const val HANDSHAKE_TIMEOUT_MS = 10_000
        private const val UDP_POLL_TIMEOUT_MS = 500
        private const val STREAM_BUFFER_BYTES = 16 * 1024
        private const val MAX_UDP_PACKET_BYTES = 65_535
        private const val MAX_UDP_FLOWS_PER_ASSOCIATION = 128
    }
}
