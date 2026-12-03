package com.khayali.kni.http

import com.khayali.kni.db.TrafficDao
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.net.DefaultOutboundConnectionManager
import com.khayali.kni.net.IpValidator
import com.khayali.kni.net.OpenedConnection
import com.khayali.kni.net.ResolvedTarget
import com.khayali.kni.proxy.BodyFraming
import com.khayali.kni.proxy.CaptureBuffer
import com.khayali.kni.proxy.Http1Codec
import com.khayali.kni.proxy.HttpHeader
import com.khayali.kni.proxy.HttpHead
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.IDN
import java.net.URI
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

data class HttpRequestDraft(
    val method: String,
    val url: String,
    val headers: String = "",
    val body: String = "",
)

data class HttpRequestResult(
    val success: Boolean,
    val trafficId: Long?,
    val statusCode: Int?,
    val connectedIp: String?,
    val resolutionSource: String?,
    val bytesUploaded: Long,
    val bytesDownloaded: Long,
    val durationMs: Long,
    val error: String? = null,
)

/**
 * Executes an explicitly composed HTTP/1.1 request using KNI's real outbound path.
 *
 * Resolution happens before connecting, so exact/wildcard Host Overrides and the active
 * KNI DNS profile are honored. The socket is opened to a numeric IP; HTTPS then layers
 * TLS using the original host as peer name, SNI and certificate-verification identity.
 *
 * This is a normal HTTP client request. It does not MITM other apps or decrypt their
 * existing CONNECT tunnels.
 */
class HttpRequestEngine(
    private val resolver: (String, Int) -> ResolvedTarget,
    private val connector: (ResolvedTarget) -> OpenedConnection,
    private val trafficDao: TrafficDao,
    private val sslSocketFactory: SSLSocketFactory =
        SSLSocketFactory.getDefault() as SSLSocketFactory,
) {
    constructor(
        outbound: DefaultOutboundConnectionManager,
        trafficDao: TrafficDao,
    ) : this(
        resolver = { hostname, port -> outbound.resolve(hostname, port) },
        connector = { target -> outbound.openSocket(target) },
        trafficDao = trafficDao,
    )

    fun execute(draft: HttpRequestDraft): HttpRequestResult {
        val parsed = parseDraft(draft)
        val startedNanos = System.nanoTime()
        val requestBody = parsed.body
        val requestCapture = CaptureBuffer()
        requestCapture.capture(requestBody, 0, requestBody.size)
        var target: ResolvedTarget? = null
        var opened: OpenedConnection? = null
        var activeSocket: Socket? = null
        var requestHeadText = ""
        var responseHeadText = ""
        var statusCode: Int? = null
        var uploaded = 0L
        var downloaded = 0L

        try {
            target = resolver(parsed.hostname, parsed.port)
            opened = connector(target)
            activeSocket = if (parsed.scheme == "https") {
                createVerifiedTlsSocket(opened.socket, parsed.hostname, parsed.port)
            } else {
                opened.socket
            }

            val requestHead = HttpHead(
                startLine = "${parsed.method} ${parsed.pathAndQuery} HTTP/1.1",
                headers = buildList {
                    add(HttpHeader("Host", parsed.hostHeader))
                    addAll(parsed.headers)
                    add(HttpHeader("Content-Length", requestBody.size.toString()))
                    add(HttpHeader("Connection", "close"))
                },
            )
            val wireHead = Http1Codec.rewriteForUpstream(requestHead, preserveUpgrade = false)
            requestHeadText = wireHead.serialized()
            val requestBytes = requestHeadText.toByteArray(StandardCharsets.ISO_8859_1)

            val output = BufferedOutputStream(activeSocket.getOutputStream())
            output.write(requestBytes)
            if (requestBody.isNotEmpty()) output.write(requestBody)
            output.flush()
            uploaded = requestBytes.size.toLong() + requestBody.size

            val input = BufferedInputStream(activeSocket.getInputStream())
            val finalResponse = readFinalResponse(input)
            val responseHead = finalResponse.first
            statusCode = finalResponse.second
            responseHeadText = responseHead.serialized()
            val responseHeadBytes = responseHeadText.toByteArray(StandardCharsets.ISO_8859_1).size.toLong()

            val responseCapture = CaptureBuffer()
            val noResponseBody = parsed.method == "HEAD" ||
                statusCode == 204 || statusCode == 205 || statusCode == 304
            val hasExplicitFraming = responseHead.first("content-length") != null ||
                responseHead.first("transfer-encoding") != null
            val responseBodyBytes = when {
                noResponseBody -> 0L
                !hasExplicitFraming -> Http1Codec.copyUntilEof(input, DISCARD_OUTPUT, responseCapture)
                else -> Http1Codec.copyBody(
                    input,
                    DISCARD_OUTPUT,
                    Http1Codec.validateBodyFraming(responseHead),
                    responseCapture,
                )
            }
            downloaded = responseHeadBytes + responseBodyBytes

            val duration = elapsedMs(startedNanos)
            val entity = TrafficEntity(
                createdAt = System.currentTimeMillis(),
                method = parsed.method,
                url = parsed.url,
                hostname = parsed.hostname,
                port = parsed.port,
                connectedIp = opened.connectedIp,
                resolutionSource = opened.target.source.name,
                protocol = finalResponse.third,
                statusCode = statusCode,
                requestHeaders = requestHeadText,
                responseHeaders = responseHeadText,
                requestBodyPreview = requestCapture.bytes().takeIf { it.isNotEmpty() },
                responseBodyPreview = responseCapture.bytes().takeIf { it.isNotEmpty() },
                requestBodyTruncated = requestCapture.truncated,
                responseBodyTruncated = responseCapture.truncated,
                bytesUploaded = uploaded,
                bytesDownloaded = downloaded,
                durationMs = duration,
            )
            val id = persist(entity)
            return HttpRequestResult(
                success = true,
                trafficId = id,
                statusCode = statusCode,
                connectedIp = opened.connectedIp,
                resolutionSource = opened.target.source.name,
                bytesUploaded = uploaded,
                bytesDownloaded = downloaded,
                durationMs = duration,
            )
        } catch (error: Exception) {
            val duration = elapsedMs(startedNanos)
            val message = error.message ?: error.javaClass.simpleName
            val failure = TrafficEntity(
                createdAt = System.currentTimeMillis(),
                method = parsed.method,
                url = parsed.url,
                hostname = parsed.hostname,
                port = parsed.port,
                connectedIp = opened?.connectedIp,
                resolutionSource = opened?.target?.source?.name ?: target?.source?.name,
                protocol = "HTTP/1.1",
                statusCode = statusCode,
                requestHeaders = requestHeadText.ifBlank { parsed.headersText },
                responseHeaders = responseHeadText,
                requestBodyPreview = requestCapture.bytes().takeIf { it.isNotEmpty() },
                responseBodyPreview = null,
                requestBodyTruncated = requestCapture.truncated,
                responseBodyTruncated = false,
                bytesUploaded = uploaded,
                bytesDownloaded = downloaded,
                durationMs = duration,
                error = message,
            )
            val id = runCatching { persist(failure) }.getOrNull()
            return HttpRequestResult(
                success = false,
                trafficId = id,
                statusCode = statusCode,
                connectedIp = opened?.connectedIp,
                resolutionSource = opened?.target?.source?.name ?: target?.source?.name,
                bytesUploaded = uploaded,
                bytesDownloaded = downloaded,
                durationMs = duration,
                error = message,
            )
        } finally {
            runCatching { activeSocket?.close() }
            if (activeSocket !== opened?.socket) runCatching { opened?.socket?.close() }
        }
    }

    private fun createVerifiedTlsSocket(baseSocket: Socket, hostname: String, port: Int): Socket {
        val tls = sslSocketFactory.createSocket(baseSocket, hostname, port, true) as SSLSocket
        val parameters = tls.sslParameters
        parameters.endpointIdentificationAlgorithm = "HTTPS"
        if (!IpValidator.isValidIp(hostname)) {
            parameters.serverNames = listOf(SNIHostName(IDN.toASCII(hostname)))
        }
        tls.sslParameters = parameters
        tls.soTimeout = baseSocket.soTimeout
        tls.startHandshake()
        return tls
    }

    private fun readFinalResponse(input: BufferedInputStream): Triple<HttpHead, Int, String> {
        while (true) {
            val head = Http1Codec.readHead(input)
            val parts = head.startLine.split(' ', limit = 3)
            require(parts.size >= 2 && (parts[0] == "HTTP/1.0" || parts[0] == "HTTP/1.1")) {
                "Malformed or unsupported upstream HTTP status line"
            }
            val code = parts[1].toIntOrNull()
                ?: throw IllegalArgumentException("Invalid upstream status code")
            require(code in 100..599) { "HTTP status code is out of range" }
            if (code in 100..199 && code != 101) continue
            if (code == 101) {
                throw IOException("WebSocket/HTTP Upgrade is not supported by the Compose request engine")
            }
            return Triple(head, code, parts[0])
        }
    }

    private fun parseDraft(draft: HttpRequestDraft): ParsedDraft {
        val method = draft.method.trim().uppercase(Locale.ROOT)
        require(method.matches(METHOD_PATTERN)) { "Invalid HTTP method token" }
        require(method != "CONNECT") {
            "CONNECT is a tunnel method and cannot be composed as a normal HTTP request"
        }

        val uri = runCatching { URI(draft.url.trim()) }
            .getOrElse { throw IllegalArgumentException("Invalid request URL: ${it.message}") }
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: throw IllegalArgumentException("URL must include http:// or https://")
        require(scheme == "http" || scheme == "https") { "Only HTTP and HTTPS URLs are supported" }
        require(uri.rawUserInfo == null) { "User-info in request URLs is not supported" }
        require(uri.rawFragment == null) { "URL fragments are not sent to HTTP servers; remove the fragment" }

        val hostname = uri.host?.removePrefix("[")?.removeSuffix("]")
            ?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("URL must contain a valid hostname or numeric IP")
        val defaultPort = if (scheme == "https") 443 else 80
        val port = if (uri.port == -1) defaultPort else uri.port
        require(port in 1..65535) { "URL port must be between 1 and 65535" }

        val rawPath = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        require(rawPath.startsWith("/")) { "HTTP request path must start with /" }
        val pathAndQuery = rawPath + (uri.rawQuery?.let { "?$it" } ?: "")
        require(!pathAndQuery.contains('\r') && !pathAndQuery.contains('\n')) {
            "Request path contains an invalid line break"
        }

        val body = draft.body.toByteArray(StandardCharsets.UTF_8)
        require(body.size <= MAX_REQUEST_BODY_BYTES) {
            "Request body exceeds the ${MAX_REQUEST_BODY_BYTES / 1024} KiB Compose limit"
        }
        val headers = parseHeaders(draft.headers)
        val authorityHost = if (hostname.contains(':')) "[$hostname]" else hostname
        val hostHeader = if (port == defaultPort) authorityHost else "$authorityHost:$port"
        val normalizedUrl = "$scheme://$hostHeader$pathAndQuery"
        return ParsedDraft(
            method = method,
            scheme = scheme,
            hostname = hostname,
            port = port,
            url = normalizedUrl,
            pathAndQuery = pathAndQuery,
            hostHeader = hostHeader,
            headers = headers,
            headersText = headers.joinToString("\r\n") { "${it.name}: ${it.value}" },
            body = body,
        )
    }

    private fun parseHeaders(raw: String): List<HttpHeader> {
        require(raw.length <= MAX_HEADER_TEXT_CHARS) { "Request headers exceed 32 KiB" }
        val forbidden = setOf(
            "host",
            "content-length",
            "transfer-encoding",
            "connection",
            "proxy-connection",
            "proxy-authorization",
            "keep-alive",
            "expect",
            "upgrade",
            "te",
            "trailer",
        )
        return raw.replace("\r\n", "\n").split('\n')
            .filter { it.isNotBlank() }
            .map { line ->
                val colon = line.indexOf(':')
                require(colon > 0) { "Malformed request header line" }
                val name = line.substring(0, colon).trim()
                val value = line.substring(colon + 1).trim()
                require(name.matches(HEADER_NAME_PATTERN)) { "Invalid HTTP header name" }
                require(name.lowercase(Locale.ROOT) !in forbidden) {
                    "Header $name is managed by KNI and cannot be overridden"
                }
                require(value.none { it == '\r' || it == '\n' || it == '\u0000' }) {
                    "Invalid HTTP header value"
                }
                HttpHeader(name, value)
            }
    }

    private fun persist(entity: TrafficEntity): Long {
        val id = trafficDao.insert(entity)
        trafficDao.trimTo(MAX_TRAFFIC_ROWS)
        return id
    }

    private fun elapsedMs(startedAt: Long): Long =
        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt)

    private data class ParsedDraft(
        val method: String,
        val scheme: String,
        val hostname: String,
        val port: Int,
        val url: String,
        val pathAndQuery: String,
        val hostHeader: String,
        val headers: List<HttpHeader>,
        val headersText: String,
        val body: ByteArray,
    )

    companion object {
        const val MAX_REQUEST_BODY_BYTES = 1024 * 1024
        const val MAX_TRAFFIC_ROWS = 2_000
        private const val MAX_HEADER_TEXT_CHARS = 32 * 1024
        private val METHOD_PATTERN = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        private val HEADER_NAME_PATTERN = Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+")
        private val DISCARD_OUTPUT = object : OutputStream() {
            override fun write(value: Int) = Unit
            override fun write(bytes: ByteArray, offset: Int, length: Int) = Unit
        }
    }
}
