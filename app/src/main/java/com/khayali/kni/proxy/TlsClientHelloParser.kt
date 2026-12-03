package com.khayali.kni.proxy

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/** Metadata visible in a TLS ClientHello without terminating or decrypting TLS. */
internal data class TlsClientHelloMetadata(
    val versions: String,
    val serverName: String?,
    val alpnProtocols: String?,
    val cipherSuites: String,
)

internal object TlsClientHelloParser {
    private const val CONTENT_TYPE_HANDSHAKE = 22
    private const val HANDSHAKE_CLIENT_HELLO = 1
    private const val MAX_RECORD_LENGTH = 18_432
    private const val MAX_HANDSHAKE_LENGTH = 65_535

    fun parse(tunnelBytes: ByteArray): TlsClientHelloMetadata? {
        if (tunnelBytes.size < 9) return null
        var offset = 0
        val handshake = ByteArrayOutputStream()

        while (offset + 5 <= tunnelBytes.size) {
            val contentType = u8(tunnelBytes, offset)
            val recordLength = u16(tunnelBytes, offset + 3)
            if (contentType != CONTENT_TYPE_HANDSHAKE || recordLength > MAX_RECORD_LENGTH) return null
            if (offset + 5 + recordLength > tunnelBytes.size) return null

            handshake.write(tunnelBytes, offset + 5, recordLength)
            offset += 5 + recordLength

            val bytes = handshake.toByteArray()
            if (bytes.size >= 4) {
                if (u8(bytes, 0) != HANDSHAKE_CLIENT_HELLO) return null
                val handshakeLength = u24(bytes, 1)
                if (handshakeLength > MAX_HANDSHAKE_LENGTH) return null
                if (bytes.size >= 4 + handshakeLength) {
                    return parseClientHelloBody(bytes.copyOfRange(4, 4 + handshakeLength))
                }
            }
        }
        return null
    }

    private fun parseClientHelloBody(body: ByteArray): TlsClientHelloMetadata? = runCatching {
        val cursor = Cursor(body)
        val legacyVersion = cursor.readU16()
        cursor.skip(32)

        val sessionIdLength = cursor.readU8()
        require(sessionIdLength <= 32)
        cursor.skip(sessionIdLength)

        val cipherLength = cursor.readU16()
        require(cipherLength > 0 && cipherLength % 2 == 0)
        val cipherBytes = cursor.readBytes(cipherLength)
        val cipherSuites = cipherBytes.asList().chunked(2).map { pair ->
            "0x%02X%02X".format(Locale.ROOT, pair[0].toInt() and 0xff, pair[1].toInt() and 0xff)
        }

        val compressionLength = cursor.readU8()
        cursor.skip(compressionLength)

        var versions: List<Int> = emptyList()
        var serverName: String? = null
        var alpn: List<String> = emptyList()

        if (cursor.remaining() > 0) {
            val extensionsLength = cursor.readU16()
            require(extensionsLength <= cursor.remaining())
            val extensions = Cursor(cursor.readBytes(extensionsLength))
            while (extensions.remaining() > 0) {
                require(extensions.remaining() >= 4)
                val type = extensions.readU16()
                val length = extensions.readU16()
                val data = extensions.readBytes(length)
                when (type) {
                    0 -> serverName = parseServerName(data) ?: serverName
                    16 -> alpn = parseAlpn(data).ifEmpty { alpn }
                    43 -> versions = parseSupportedVersions(data).ifEmpty { versions }
                }
            }
        }

        val names = (if (versions.isEmpty()) listOf(legacyVersion) else versions)
            .mapNotNull(::versionName)
            .distinct()
        TlsClientHelloMetadata(
            versions = names.joinToString(", ").ifBlank { "Unknown TLS version (0x%04X)".format(legacyVersion) },
            serverName = serverName,
            alpnProtocols = alpn.distinct().joinToString(", ").ifBlank { null },
            cipherSuites = cipherSuites.joinToString(", "),
        )
    }.getOrNull()

    private fun parseServerName(data: ByteArray): String? = runCatching {
        val cursor = Cursor(data)
        val listLength = cursor.readU16()
        require(listLength <= cursor.remaining())
        val list = Cursor(cursor.readBytes(listLength))
        while (list.remaining() >= 3) {
            val nameType = list.readU8()
            val nameLength = list.readU16()
            val name = String(list.readBytes(nameLength), StandardCharsets.US_ASCII)
            if (nameType == 0 && name.isNotBlank()) return name.lowercase(Locale.ROOT)
        }
        null
    }.getOrNull()

    private fun parseAlpn(data: ByteArray): List<String> = runCatching {
        val cursor = Cursor(data)
        val listLength = cursor.readU16()
        require(listLength <= cursor.remaining())
        val list = Cursor(cursor.readBytes(listLength))
        buildList {
            while (list.remaining() > 0) {
                val length = list.readU8()
                require(length > 0)
                add(String(list.readBytes(length), StandardCharsets.US_ASCII))
            }
        }
    }.getOrDefault(emptyList())

    private fun parseSupportedVersions(data: ByteArray): List<Int> = runCatching {
        val cursor = Cursor(data)
        val length = cursor.readU8()
        require(length % 2 == 0 && length <= cursor.remaining())
        val vector = Cursor(cursor.readBytes(length))
        buildList {
            while (vector.remaining() >= 2) add(vector.readU16())
        }
    }.getOrDefault(emptyList())

    private fun versionName(value: Int): String? = when (value) {
        0x0304 -> "TLS 1.3"
        0x0303 -> "TLS 1.2"
        0x0302 -> "TLS 1.1"
        0x0301 -> "TLS 1.0"
        0x0300 -> "SSL 3.0"
        else -> null
    }

    private fun u8(bytes: ByteArray, offset: Int): Int = bytes[offset].toInt() and 0xff

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (u8(bytes, offset) shl 8) or u8(bytes, offset + 1)

    private fun u24(bytes: ByteArray, offset: Int): Int =
        (u8(bytes, offset) shl 16) or (u8(bytes, offset + 1) shl 8) or u8(bytes, offset + 2)

    private class Cursor(private val bytes: ByteArray) {
        private var position = 0

        fun remaining(): Int = bytes.size - position

        fun readU8(): Int {
            require(remaining() >= 1)
            return bytes[position++].toInt() and 0xff
        }

        fun readU16(): Int {
            require(remaining() >= 2)
            val value = ((bytes[position].toInt() and 0xff) shl 8) or
                (bytes[position + 1].toInt() and 0xff)
            position += 2
            return value
        }

        fun readBytes(length: Int): ByteArray {
            require(length >= 0 && length <= remaining())
            return bytes.copyOfRange(position, position + length).also { position += length }
        }

        fun skip(length: Int) {
            require(length >= 0 && length <= remaining())
            position += length
        }
    }
}
