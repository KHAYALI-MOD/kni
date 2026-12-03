package com.khayali.kni.proxy

import com.khayali.kni.net.IpValidator

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

internal data class HttpHeader(val name: String, val value: String) {
    val lowerName: String get() = name.lowercase(Locale.ROOT)
}

internal data class HttpHead(val startLine: String, val headers: List<HttpHeader>) {
    fun first(name: String): String? = headers.firstOrNull { it.lowerName == name.lowercase(Locale.ROOT) }?.value
    fun serialized(): String = buildString {
        append(startLine).append("\r\n")
        headers.forEach { append(it.name).append(": ").append(it.value).append("\r\n") }
        append("\r\n")
    }
}

internal data class HostPort(val host: String, val port: Int)

internal class CaptureBuffer(private val limit: Int = 10 * 1024) {
    private val output = ByteArrayOutputStream(limit)
    var truncated: Boolean = false
        private set

    fun capture(bytes: ByteArray, offset: Int, length: Int) {
        val room = limit - output.size()
        if (room <= 0) {
            if (length > 0) truncated = true
            return
        }
        val count = minOf(room, length)
        output.write(bytes, offset, count)
        if (count < length) truncated = true
    }

    fun bytes(): ByteArray = output.toByteArray()
}

internal object Http1Codec {
    const val MAX_HEADER_BYTES = 32 * 1024
    const val MAX_LINE_BYTES = 8 * 1024

    fun readHead(input: BufferedInputStream): HttpHead {
        var total = 0
        val start = readLine(input).also { total += it.toByteArray(StandardCharsets.ISO_8859_1).size + 2 }
        if (start.isEmpty()) throw EOFException("Connection closed before HTTP start line")
        val headers = mutableListOf<HttpHeader>()
        while (true) {
            val line = readLine(input)
            total += line.toByteArray(StandardCharsets.ISO_8859_1).size + 2
            if (total > MAX_HEADER_BYTES) throw IllegalArgumentException("HTTP headers exceed $MAX_HEADER_BYTES bytes")
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon <= 0) throw IllegalArgumentException("Malformed HTTP header line")
            val name = line.substring(0, colon).trim()
            val value = line.substring(colon + 1).trim()
            if (!name.matches(Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+"))) {
                throw IllegalArgumentException("Invalid HTTP header name")
            }
            if (value.any { it == '\r' || it == '\n' || it == '\u0000' }) {
                throw IllegalArgumentException("Invalid HTTP header value")
            }
            headers += HttpHeader(name, value)
        }
        return HttpHead(start, headers)
    }

    fun readLine(input: InputStream): String {
        val out = ByteArrayOutputStream()
        while (true) {
            when (val next = input.read()) {
                -1 -> throw EOFException("Unexpected end of stream before CRLF")
                '\n'.code -> throw IllegalArgumentException("HTTP lines must end with CRLF")
                '\r'.code -> {
                    if (input.read() != '\n'.code) {
                        throw IllegalArgumentException("HTTP lines must end with CRLF")
                    }
                    return String(out.toByteArray(), StandardCharsets.ISO_8859_1)
                }
                else -> {
                    out.write(next)
                    if (out.size() > MAX_LINE_BYTES) {
                        throw IllegalArgumentException("HTTP line is too long")
                    }
                }
            }
        }
    }

    fun parseHostPort(authority: String, defaultPort: Int): HostPort {
        val value = authority.trim()
        require(defaultPort in 1..65535) { "Default port out of range" }
        require(value.isNotEmpty()) { "Missing destination host" }
        if (value.startsWith("[")) {
            val close = value.indexOf(']')
            require(close > 1) { "Malformed bracketed IPv6 authority" }
            val host = value.substring(1, close)
            require(IpValidator.isValidIpv6(host)) { "Bracketed authority must contain a valid IPv6 address" }
            val remainder = value.substring(close + 1)
            val port = if (remainder.isEmpty()) defaultPort else {
                require(remainder.startsWith(":")) { "Malformed authority port" }
                remainder.substring(1).toIntOrNull() ?: error("Invalid port")
            }
            require(port in 1..65535) { "Port out of range" }
            return HostPort(host, port)
        }
        val colon = value.lastIndexOf(':')
        if (colon > 0 && value.indexOf(':') == colon) {
            val host = value.substring(0, colon)
            val port = value.substring(colon + 1).toIntOrNull() ?: error("Invalid port")
            require(port in 1..65535) { "Port out of range" }
            return HostPort(host, port)
        }
        // Unbracketed IPv6 is accepted only as a literal with the default port.
        return HostPort(value, defaultPort)
    }

    fun rewriteForUpstream(head: HttpHead, preserveUpgrade: Boolean): HttpHead {
        val connectionTokens = head.headers
            .filter { it.lowerName == "connection" }
            .flatMap { it.value.split(',') }
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() }
        val filtered = head.headers.filter { header ->
            header.lowerName !in setOf("proxy-connection", "proxy-authorization", "keep-alive", "connection") &&
                (header.lowerName !in connectionTokens || (preserveUpgrade && header.lowerName == "upgrade"))
        }.toMutableList()
        if (preserveUpgrade && head.first("upgrade") != null) {
            filtered += HttpHeader("Connection", "Upgrade")
        } else {
            filtered += HttpHeader("Connection", "close")
        }
        return HttpHead(head.startLine, filtered)
    }

    fun validateBodyFraming(head: HttpHead): BodyFraming {
        val contentLengths = head.headers
            .filter { it.lowerName == "content-length" }
            .map { it.value.trim() }
            .distinct()
        val transferEncodingHeaders = head.headers.filter { it.lowerName == "transfer-encoding" }
        val transferEncodings = transferEncodingHeaders
            .flatMap { it.value.split(',') }
            .map { it.trim().lowercase(Locale.ROOT) }

        if (contentLengths.size > 1) throw IllegalArgumentException("Conflicting Content-Length headers")
        if (contentLengths.isNotEmpty() && transferEncodingHeaders.isNotEmpty()) {
            throw IllegalArgumentException("Both Content-Length and Transfer-Encoding are present")
        }
        if (transferEncodingHeaders.isNotEmpty() && transferEncodings.any { it.isEmpty() }) {
            throw IllegalArgumentException("Malformed Transfer-Encoding list")
        }
        if (transferEncodings.count { it == "chunked" } > 1) {
            throw IllegalArgumentException("Transfer-Encoding must not contain chunked more than once")
        }
        if (transferEncodings.isNotEmpty()) {
            if (transferEncodings.last() != "chunked") {
                throw UnsupportedOperationException("Unsupported Transfer-Encoding")
            }
            return BodyFraming.Chunked
        }
        val length = contentLengths.firstOrNull()?.toLongOrNull()
        if (contentLengths.isNotEmpty() && (length == null || length < 0)) {
            throw IllegalArgumentException("Invalid Content-Length")
        }
        return if (length != null) BodyFraming.Length(length) else BodyFraming.None
    }

    fun copyBody(input: InputStream, output: OutputStream, framing: BodyFraming, capture: CaptureBuffer): Long {
        return when (framing) {
            BodyFraming.None -> 0L
            is BodyFraming.Length -> copyExactly(input, output, framing.length, capture)
            BodyFraming.Chunked -> copyChunked(input, output, capture)
        }
    }

    fun copyUntilEof(input: InputStream, output: OutputStream, capture: CaptureBuffer): Long {
        val buffer = ByteArray(8192)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            output.write(buffer, 0, count)
            capture.capture(buffer, 0, count)
            total += count
        }
        return total
    }

    private fun copyExactly(input: InputStream, output: OutputStream, length: Long, capture: CaptureBuffer): Long {
        var remaining = length
        val buffer = ByteArray(8192)
        var total = 0L
        while (remaining > 0) {
            val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (count < 0) throw EOFException("Body ended before Content-Length bytes were received")
            if (count == 0) continue
            output.write(buffer, 0, count)
            capture.capture(buffer, 0, count)
            remaining -= count
            total += count
        }
        return total
    }

    private fun copyChunked(input: InputStream, output: OutputStream, capture: CaptureBuffer): Long {
        var total = 0L
        while (true) {
            val line = readLine(input)
            val wireLine = (line + "\r\n").toByteArray(StandardCharsets.ISO_8859_1)
            output.write(wireLine)
            capture.capture(wireLine, 0, wireLine.size)
            val sizeToken = line.substringBefore(';').trim()
            val size = sizeToken.toLongOrNull(16) ?: throw IllegalArgumentException("Invalid chunk size")
            if (size == 0L) {
                var trailerBytes = 0
                while (true) {
                    val trailer = readLine(input)
                    val wireTrailer = (trailer + "\r\n").toByteArray(StandardCharsets.ISO_8859_1)
                    trailerBytes += wireTrailer.size
                    if (trailerBytes > MAX_HEADER_BYTES) {
                        throw IllegalArgumentException("Chunk trailers exceed $MAX_HEADER_BYTES bytes")
                    }
                    output.write(wireTrailer)
                    capture.capture(wireTrailer, 0, wireTrailer.size)
                    if (trailer.isEmpty()) return total
                }
            }
            total += copyExactly(input, output, size, capture)
            val cr = input.read()
            val lf = input.read()
            if (cr != '\r'.code || lf != '\n'.code) throw IllegalArgumentException("Malformed chunk terminator")
            output.write(byteArrayOf('\r'.code.toByte(), '\n'.code.toByte()))
            capture.capture(byteArrayOf('\r'.code.toByte(), '\n'.code.toByte()), 0, 2)
        }
    }
}

internal sealed class BodyFraming {
    data object None : BodyFraming()
    data class Length(val length: Long) : BodyFraming()
    data object Chunked : BodyFraming()
}
