package com.khayali.kni.proxy

import com.khayali.kni.db.TrafficDao
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.net.DefaultOutboundConnectionManager
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicLong

/** Explicit HTTP proxy, bound to loopback only. */
class ProxyServer(
    private val outbound: DefaultOutboundConnectionManager,
    private val trafficDao: TrafficDao,
    private val listenPort: Int = 8080,
) {
    private val workers: ExecutorService = Executors.newCachedThreadPool()
    private val connectionSlots = Semaphore(MAX_CONCURRENT_CLIENTS)
    private val activeSockets = CopyOnWriteArraySet<Socket>()
    @Volatile private var listener: ServerSocket? = null
    @Volatile private var running = false
    private var acceptThread: Thread? = null

    @Synchronized
    @Throws(IOException::class)
    fun start(): Int {
        if (running) return listenPort
        require(listenPort in 1..65535)
        val server = ServerSocket()
        server.reuseAddress = true
        server.bind(InetSocketAddress(InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), listenPort), 64)
        listener = server
        running = true
        acceptThread = Thread({ acceptLoop(server) }, "KNI-Proxy-Accept").apply {
            isDaemon = true
            start()
        }
        return listenPort
    }

    @Synchronized
    fun stop() {
        running = false
        runCatching { listener?.close() }
        listener = null
        activeSockets.forEach { runCatching { it.close() } }
        activeSockets.clear()
        workers.shutdownNow()
        workers.awaitTermination(2, TimeUnit.SECONDS)
        acceptThread = null
    }

    fun isRunning(): Boolean = running

    private fun acceptLoop(server: ServerSocket) {
        while (running) {
            try {
                val client = server.accept()
                client.tcpNoDelay = true
                client.soTimeout = 120_000
                if (!connectionSlots.tryAcquire()) {
                    runCatching { writeError(BufferedOutputStream(client.getOutputStream()), 503, "Proxy connection limit reached") }
                    runCatching { client.close() }
                    continue
                }
                activeSockets += client
                try {
                    workers.execute {
                        try {
                            handleClient(client)
                        } finally {
                            connectionSlots.release()
                        }
                    }
                } catch (rejected: java.util.concurrent.RejectedExecutionException) {
                    connectionSlots.release()
                    activeSockets.remove(client)
                    runCatching { client.close() }
                    if (!running) break
                }
            } catch (_: SocketException) {
                if (running) continue else break
            } catch (_: IOException) {
                if (!running) break
            }
        }
    }

    private fun handleClient(client: Socket) {
        val clientInput = BufferedInputStream(client.getInputStream())
        val clientOutput = BufferedOutputStream(client.getOutputStream())
        var requestHead: HttpHead? = null
        var requestInfo: RequestInfo? = null
        val startedAt = System.nanoTime()
        try {
            val head = Http1Codec.readHead(clientInput)
            requestHead = head
            val requestLine = parseRequestLine(head.startLine)
            if (requestLine.method.equals("CONNECT", ignoreCase = true)) {
                val authority = Http1Codec.parseHostPort(requestLine.target, 443)
                val info = RequestInfo(
                    method = "CONNECT",
                    hostname = authority.host,
                    port = authority.port,
                    path = "",
                    version = requestLine.version,
                    url = "https://${formatHostForUrl(authority.host)}:${authority.port}",
                )
                requestInfo = info
                handleConnect(client, clientInput, clientOutput, head, authority, startedAt)
                return
            }

            val info = parseRequestInfo(head, requestLine)
            requestInfo = info
            handleHttp(client, clientInput, clientOutput, head, info, startedAt)
        } catch (error: Exception) {
            val status = when (error) {
                is UnsupportedOperationException -> 501
                is IllegalArgumentException -> 400
                else -> 502
            }
            runCatching { writeError(clientOutput, status, error.message ?: "Proxy error") }
            recordFailure(requestHead, requestInfo, status, error, startedAt)
        } finally {
            activeSockets.remove(client)
            runCatching { client.close() }
        }
    }

    private fun handleConnect(
        client: Socket,
        clientInput: BufferedInputStream,
        clientOutput: BufferedOutputStream,
        head: HttpHead,
        authority: HostPort,
        startedAt: Long,
    ) {
        val opened = outbound.openSocket(authority.host, authority.port)
        activeSockets += opened.socket
        val tunnelUploadCapture = CaptureBuffer()
        val tunnelDownloadCapture = CaptureBuffer()
        try {
            clientOutput.write("HTTP/1.1 200 Connection Established\r\nProxy-Agent: KNI\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
            clientOutput.flush()
            val counts = relayBidirectional(
                client, clientInput, clientOutput, opened.socket,
                uploadCapture = tunnelUploadCapture,
                downloadCapture = tunnelDownloadCapture,
            )
            val tlsMetadata = TlsClientHelloParser.parse(tunnelUploadCapture.bytes())
            val tlsHandshakeStatus = when {
                tlsMetadata != null -> "CLIENT_HELLO_PARSED"
                tunnelUploadCapture.bytes().isNotEmpty() -> "CLIENT_HELLO_NOT_RECOGNIZED_OR_INCOMPLETE"
                else -> "NO_CLIENT_HELLO_CAPTURED"
            }
            saveTraffic(
                method = "CONNECT",
                url = "https://${formatHostForUrl(authority.host)}:${authority.port}",
                hostname = authority.host,
                port = authority.port,
                connectedIp = opened.connectedIp,
                source = opened.target.source.name,
                statusCode = 200,
                requestHeaders = head.serialized(),
                responseHeaders = "HTTP/1.1 200 Connection Established\r\nProxy-Agent: KNI\r\n",
                requestBody = tunnelUploadCapture.bytes().takeIf { it.isNotEmpty() },
                responseBody = tunnelDownloadCapture.bytes().takeIf { it.isNotEmpty() },
                requestTruncated = tunnelUploadCapture.truncated,
                responseTruncated = tunnelDownloadCapture.truncated,
                bytesUploaded = counts.first,
                bytesDownloaded = counts.second,
                durationMs = elapsedMs(startedAt),
                tlsVersion = tlsMetadata?.versions,
                tlsSni = tlsMetadata?.serverName,
                tlsAlpn = tlsMetadata?.alpnProtocols,
                tlsCipherSuites = tlsMetadata?.cipherSuites,
                tlsHandshakeStatus = tlsHandshakeStatus,
            )
        } finally {
            activeSockets.remove(opened.socket)
            runCatching { opened.socket.close() }
        }
    }

    private fun handleHttp(
        client: Socket,
        clientInput: BufferedInputStream,
        clientOutput: BufferedOutputStream,
        originalHead: HttpHead,
        info: RequestInfo,
        startedAt: Long,
    ) {
        val requestBodyCapture = CaptureBuffer()
        val responseBodyCapture = CaptureBuffer()
        val requestFraming = Http1Codec.validateBodyFraming(originalHead)
        val expectContinue = originalHead.headers
            .filter { it.lowerName == "expect" }
            .flatMap { it.value.split(',') }
            .any { it.trim().equals("100-continue", ignoreCase = true) }
        val isUpgrade = originalHead.first("upgrade") != null &&
            originalHead.headers.any { it.lowerName == "connection" && it.value.split(',').any { token -> token.trim().equals("upgrade", true) } }

        val opened = outbound.openSocket(info.hostname, info.port)
        activeSockets += opened.socket
        try {
            val upstreamInput = BufferedInputStream(opened.socket.getInputStream())
            val upstreamOutput = BufferedOutputStream(opened.socket.getOutputStream())

            var requestHeadForUpstream = originalHead
            if (requestHeadForUpstream.first("host") == null) {
                val authorityHost = formatHostForUrl(info.hostname)
                val hostValue = if (info.port == 80) authorityHost else "$authorityHost:${info.port}"
                requestHeadForUpstream = requestHeadForUpstream.copy(
                    headers = requestHeadForUpstream.headers + HttpHeader("Host", hostValue),
                )
            }
            val forwarded = Http1Codec.rewriteForUpstream(requestHeadForUpstream, preserveUpgrade = isUpgrade)
            val upstreamRequestLine = "${info.method} ${info.path} ${info.version}"
            upstreamOutput.write(forwarded.copy(startLine = upstreamRequestLine).serialized().toByteArray(StandardCharsets.ISO_8859_1))
            upstreamOutput.flush()

            val responseBeforeBody = if (expectContinue) {
                readContinueOrFinalResponse(upstreamInput, clientOutput)
            } else {
                null
            }

            val uploadedBody: Long
            val finalResponse: Pair<HttpHead, Int>
            if (responseBeforeBody == null) {
                uploadedBody = Http1Codec.copyBody(clientInput, upstreamOutput, requestFraming, requestBodyCapture)
                upstreamOutput.flush()
                finalResponse = readFinalResponse(upstreamInput, clientOutput)
            } else if (responseBeforeBody.second == 100) {
                uploadedBody = Http1Codec.copyBody(clientInput, upstreamOutput, requestFraming, requestBodyCapture)
                upstreamOutput.flush()
                finalResponse = readFinalResponse(upstreamInput, clientOutput)
            } else {
                uploadedBody = 0L
                finalResponse = responseBeforeBody
            }
            val responseHead = finalResponse.first
            val statusCode = finalResponse.second

            val responseIsUpgrade = statusCode == 101
            val noResponseBody = info.method.equals("HEAD", true) || statusCode == 204 || statusCode == 205 || statusCode == 304
            val responseFraming = if (responseIsUpgrade || noResponseBody) {
                BodyFraming.None
            } else {
                Http1Codec.validateBodyFraming(responseHead)
            }
            val clientResponseHead = Http1Codec.rewriteForUpstream(responseHead, preserveUpgrade = responseIsUpgrade)
            clientOutput.write(clientResponseHead.serialized().toByteArray(StandardCharsets.ISO_8859_1))
            clientOutput.flush()

            if (responseIsUpgrade) {
                val counts = relayBidirectional(
                    client, clientInput, clientOutput, opened.socket, upstreamInput, upstreamOutput,
                    uploadCapture = requestBodyCapture,
                    downloadCapture = responseBodyCapture,
                )
                val webSocketHandshake = originalHead.first("upgrade")
                    ?.equals("websocket", ignoreCase = true) == true &&
                    responseHead.first("upgrade")?.equals("websocket", ignoreCase = true) == true
                val webSocketJson = if (webSocketHandshake) {
                    WebSocketFrameParser.parse(
                        clientToServer = requestBodyCapture.bytes(),
                        serverToClient = responseBodyCapture.bytes(),
                        clientPreviewTruncated = requestBodyCapture.truncated,
                        serverPreviewTruncated = responseBodyCapture.truncated,
                    ).toJson()
                } else {
                    null
                }
                saveTraffic(
                    method = info.method, url = info.url, hostname = info.hostname, port = info.port,
                    connectedIp = opened.connectedIp, source = opened.target.source.name, statusCode = statusCode,
                    requestHeaders = originalHead.serialized(), responseHeaders = responseHead.serialized(),
                    requestBody = requestBodyCapture.bytes(), responseBody = responseBodyCapture.bytes(),
                    requestTruncated = requestBodyCapture.truncated, responseTruncated = responseBodyCapture.truncated,
                    bytesUploaded = uploadedBody + counts.first, bytesDownloaded = counts.second,
                    durationMs = elapsedMs(startedAt),
                    protocol = if (webSocketHandshake) "WebSocket" else "HTTP/1.1 Upgrade",
                    webSocketDataJson = webSocketJson,
                )
                return
            }

            val downloadedBody = if (responseFraming == BodyFraming.None && !noResponseBody &&
                responseHead.first("content-length") == null && responseHead.first("transfer-encoding") == null
            ) {
                Http1Codec.copyUntilEof(upstreamInput, clientOutput, responseBodyCapture)
            } else {
                Http1Codec.copyBody(upstreamInput, clientOutput, responseFraming, responseBodyCapture)
            }
            clientOutput.flush()

            saveTraffic(
                method = info.method, url = info.url, hostname = info.hostname, port = info.port,
                connectedIp = opened.connectedIp, source = opened.target.source.name, statusCode = statusCode,
                requestHeaders = originalHead.serialized(), responseHeaders = responseHead.serialized(),
                requestBody = requestBodyCapture.bytes(), responseBody = responseBodyCapture.bytes(),
                requestTruncated = requestBodyCapture.truncated, responseTruncated = responseBodyCapture.truncated,
                bytesUploaded = uploadedBody, bytesDownloaded = downloadedBody,
                durationMs = elapsedMs(startedAt),
            )
        } finally {
            activeSockets.remove(opened.socket)
            runCatching { opened.socket.close() }
        }
    }


    private fun readFinalResponse(
        input: BufferedInputStream,
        clientOutput: BufferedOutputStream,
    ): Pair<HttpHead, Int> {
        while (true) {
            val head = Http1Codec.readHead(input)
            val parts = head.startLine.split(' ', limit = 3)
            if (parts.size < 2 || (parts[0] != "HTTP/1.0" && parts[0] != "HTTP/1.1")) {
                throw IllegalArgumentException("Malformed or unsupported upstream HTTP status line")
            }
            val status = parts[1].toIntOrNull()
                ?: throw IllegalArgumentException("Invalid upstream status code")
            if (status in 100..199 && status != 101) {
                clientOutput.write(head.serialized().toByteArray(StandardCharsets.ISO_8859_1))
                clientOutput.flush()
                continue
            }
            return head to status
        }
    }

    private fun readContinueOrFinalResponse(
        input: BufferedInputStream,
        clientOutput: BufferedOutputStream,
    ): Pair<HttpHead, Int> {
        while (true) {
            val head = Http1Codec.readHead(input)
            val parts = head.startLine.split(' ', limit = 3)
            if (parts.size < 2 || (parts[0] != "HTTP/1.0" && parts[0] != "HTTP/1.1")) {
                throw IllegalArgumentException("Malformed or unsupported upstream HTTP status line")
            }
            val status = parts[1].toIntOrNull()
                ?: throw IllegalArgumentException("Invalid upstream status code")
            if (status in 100..199 && status != 101) {
                clientOutput.write(head.serialized().toByteArray(StandardCharsets.ISO_8859_1))
                clientOutput.flush()
                if (status == 100) return head to status
                continue
            }
            return head to status
        }
    }

    private fun formatHostForUrl(host: String): String =
        if (host.contains(':') && !host.startsWith("[")) "[$host]" else host

    private fun parseRequestLine(value: String): RequestLine {
        val parts = value.split(' ', limit = 3)
        require(parts.size == 3) { "Malformed HTTP request line" }
        require(parts[2] == "HTTP/1.0" || parts[2] == "HTTP/1.1") {
            "Only HTTP/1.0 and HTTP/1.1 proxy requests are supported in this phase"
        }
        return RequestLine(parts[0].uppercase(Locale.ROOT), parts[1], parts[2])
    }

    private fun parseRequestInfo(head: HttpHead, line: RequestLine): RequestInfo {
        if (line.target.startsWith("http://", ignoreCase = true)) {
            val uri = URI(line.target)
            require(uri.rawUserInfo == null) { "User-info in absolute request target is not supported" }
            val authority = uri.rawAuthority ?: throw IllegalArgumentException("Missing HTTP authority")
            val hostPort = Http1Codec.parseHostPort(authority, if (uri.port > 0) uri.port else 80)
            head.first("host")?.let { hostHeader ->
                val headerAuthority = Http1Codec.parseHostPort(hostHeader, hostPort.port)
                require(headerAuthority.host.equals(hostPort.host, ignoreCase = true) && headerAuthority.port == hostPort.port) {
                    "Host header does not match the absolute request target"
                }
            }
            val path = (uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/") +
                (uri.rawQuery?.let { "?$it" } ?: "")
            return RequestInfo(line.method, hostPort.host, hostPort.port, path, line.version, line.target)
        }
        require(!line.target.startsWith("https://", ignoreCase = true)) {
            "HTTPS requests must use CONNECT"
        }
        val hostHeader = head.first("host") ?: throw IllegalArgumentException("Origin-form request is missing Host header")
        val hostPort = Http1Codec.parseHostPort(hostHeader, 80)
        require(line.target.startsWith('/') || line.target == "*") { "Unsupported request-target form" }
        val url = "http://${formatHostForUrl(hostPort.host)}:${hostPort.port}${if (line.target == "*") "/*" else line.target}"
        return RequestInfo(line.method, hostPort.host, hostPort.port, line.target, line.version, url)
    }

    private fun relayBidirectional(
        client: Socket,
        clientInput: BufferedInputStream,
        clientOutput: BufferedOutputStream,
        upstream: Socket,
        upstreamInput: BufferedInputStream = BufferedInputStream(upstream.getInputStream()),
        upstreamOutput: BufferedOutputStream = BufferedOutputStream(upstream.getOutputStream()),
        uploadCapture: CaptureBuffer? = null,
        downloadCapture: CaptureBuffer? = null,
    ): Pair<Long, Long> {
        val upload = AtomicLong(0)
        val download = AtomicLong(0)
        val completed = CountDownLatch(2)

        workers.execute {
            try {
                upload.set(copyTunnel(clientInput, upstreamOutput, uploadCapture))
            } catch (_: Exception) {
            } finally {
                runCatching { upstream.shutdownOutput() }
                completed.countDown()
            }
        }
        workers.execute {
            try {
                download.set(copyTunnel(upstreamInput, clientOutput, downloadCapture))
            } catch (_: Exception) {
            } finally {
                runCatching { client.shutdownOutput() }
                completed.countDown()
            }
        }
        completed.await()
        return upload.get() to download.get()
    }

    private fun copyTunnel(
        input: BufferedInputStream,
        output: BufferedOutputStream,
        capture: CaptureBuffer? = null,
    ): Long {
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            output.write(buffer, 0, count)
            output.flush()
            capture?.capture(buffer, 0, count)
            total += count
        }
        return total
    }

    private fun writeError(output: BufferedOutputStream, status: Int, message: String) {
        val phrase = when (status) {
            400 -> "Bad Request"
            501 -> "Not Implemented"
            else -> "Bad Gateway"
        }
        val body = "KNI $status $phrase\n$message".toByteArray(StandardCharsets.UTF_8)
        val header = "HTTP/1.1 $status $phrase\r\nContent-Type: text/plain; charset=utf-8\r\n" +
            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        output.write(header.toByteArray(StandardCharsets.ISO_8859_1))
        output.write(body)
        output.flush()
    }

    private fun recordFailure(head: HttpHead?, info: RequestInfo?, status: Int, error: Exception, startedAt: Long) {
        runCatching {
            trafficDao.insert(
                TrafficEntity(
                    method = info?.method ?: head?.startLine?.substringBefore(' ') ?: "UNKNOWN",
                    url = info?.url ?: "",
                    hostname = info?.hostname ?: "",
                    port = info?.port ?: 0,
                    connectedIp = null,
                    resolutionSource = null,
                    statusCode = status,
                    requestHeaders = head?.serialized().orEmpty(),
                    responseHeaders = "",
                    requestBodyPreview = null,
                    responseBodyPreview = null,
                    requestBodyTruncated = false,
                    responseBodyTruncated = false,
                    bytesUploaded = 0,
                    bytesDownloaded = 0,
                    durationMs = elapsedMs(startedAt),
                    error = error.message ?: error.javaClass.simpleName,
                ),
            )
            trafficDao.trimTo(MAX_TRAFFIC_ROWS)
        }
    }

    private fun saveTraffic(
        method: String,
        url: String,
        hostname: String,
        port: Int,
        connectedIp: String,
        source: String,
        statusCode: Int,
        requestHeaders: String,
        responseHeaders: String,
        requestBody: ByteArray?,
        responseBody: ByteArray?,
        requestTruncated: Boolean,
        responseTruncated: Boolean,
        bytesUploaded: Long,
        bytesDownloaded: Long,
        durationMs: Long,
        tlsVersion: String? = null,
        tlsSni: String? = null,
        tlsAlpn: String? = null,
        tlsCipherSuites: String? = null,
        tlsHandshakeStatus: String? = null,
        protocol: String = "HTTP/1.1",
        webSocketDataJson: String? = null,
    ) {
        runCatching {
            trafficDao.insert(
                TrafficEntity(
                    method = method,
                    url = url,
                    hostname = hostname,
                    port = port,
                    connectedIp = connectedIp,
                    resolutionSource = source,
                    statusCode = statusCode,
                    requestHeaders = requestHeaders,
                    responseHeaders = responseHeaders,
                    requestBodyPreview = requestBody,
                    responseBodyPreview = responseBody,
                    requestBodyTruncated = requestTruncated,
                    responseBodyTruncated = responseTruncated,
                    bytesUploaded = bytesUploaded,
                    bytesDownloaded = bytesDownloaded,
                    durationMs = durationMs,
                    tlsVersion = tlsVersion,
                    tlsSni = tlsSni,
                    tlsAlpn = tlsAlpn,
                    tlsCipherSuites = tlsCipherSuites,
                    tlsHandshakeStatus = tlsHandshakeStatus,
                    protocol = protocol,
                    webSocketDataJson = webSocketDataJson,
                ),
            )
            trafficDao.trimTo(MAX_TRAFFIC_ROWS)
        }
    }

    private fun elapsedMs(startedAt: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

    private data class RequestLine(val method: String, val target: String, val version: String)
    private data class RequestInfo(
        val method: String,
        val hostname: String,
        val port: Int,
        val path: String,
        val version: String,
        val url: String,
    )

    companion object {
        const val MAX_TRAFFIC_ROWS = 2_000
        private const val MAX_CONCURRENT_CLIENTS = 32
    }
}
