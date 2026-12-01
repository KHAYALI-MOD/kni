package com.khayali.kni.net

import java.net.Inet6Address
import java.net.InetAddress

/** Numeric-only IP validation and parsing. It never performs DNS resolution. */
object IpValidator {
    fun isValidIpv4(value: String): Boolean = ipv4Bytes(value) != null

    fun isValidIpv6(value: String): Boolean = ipv6Bytes(value) != null

    fun isValidIp(value: String): Boolean = isValidIpv4(value) || isValidIpv6(value)

    fun parseNumeric(value: String): InetAddress {
        ipv4Bytes(value)?.let { return InetAddress.getByAddress(it) }
        ipv6Bytes(value)?.let { return Inet6Address.getByAddress(null, it, -1) }
        throw IllegalArgumentException("Invalid numeric IPv4/IPv6 address")
    }

    private fun ipv4Bytes(value: String): ByteArray? {
        val parts = value.split('.')
        if (parts.size != 4) return null
        val numbers = parts.map { part ->
            if (part.isEmpty() || part.length > 3 || part.any { it !in '0'..'9' }) return null
            if (part.length > 1 && part.startsWith('0')) return null
            part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        }
        return ByteArray(4) { numbers[it].toByte() }
    }

    private fun ipv6Bytes(input: String): ByteArray? {
        if (input.isEmpty() || input.contains('%') || !input.contains(':')) return null
        if (input.any { !(it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' || it == ':' || it == '.') }) {
            return null
        }

        // Convert a legal dotted-decimal tail into the final two hexadecimal groups.
        val value = if (input.contains('.')) {
            val lastColon = input.lastIndexOf(':')
            if (lastColon < 0) return null
            val ipv4Tail = input.substring(lastColon + 1)
            val v4 = ipv4Bytes(ipv4Tail) ?: return null
            val first = ((v4[0].toInt() and 0xff) shl 8) or (v4[1].toInt() and 0xff)
            val second = ((v4[2].toInt() and 0xff) shl 8) or (v4[3].toInt() and 0xff)
            input.substring(0, lastColon + 1) + first.toString(16) + ":" + second.toString(16)
        } else input

        val compression = value.indexOf("::")
        val groups = if (compression >= 0) {
            if (value.indexOf("::", compression + 2) >= 0) return null
            val leftText = value.substring(0, compression)
            val rightText = value.substring(compression + 2)
            val left = parseHextets(leftText) ?: return null
            val right = parseHextets(rightText) ?: return null
            val missing = 8 - left.size - right.size
            if (missing < 1) return null
            left + List(missing) { 0 } + right
        } else {
            parseHextets(value) ?: return null
        }
        if (groups.size != 8) return null

        val bytes = ByteArray(16)
        groups.forEachIndexed { index, group ->
            bytes[index * 2] = (group shr 8).toByte()
            bytes[index * 2 + 1] = group.toByte()
        }
        return bytes
    }

    private fun parseHextets(part: String): List<Int>? {
        if (part.isEmpty()) return emptyList()
        val tokens = part.split(':')
        if (tokens.any { it.isEmpty() || it.length > 4 || it.any { ch -> !(ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F') } }) {
            return null
        }
        return tokens.map { it.toIntOrNull(16) ?: return null }
    }
}
