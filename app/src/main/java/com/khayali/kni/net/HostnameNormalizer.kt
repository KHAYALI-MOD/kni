package com.khayali.kni.net

import java.net.IDN
import java.util.Locale

object HostnameNormalizer {
    fun normalize(input: String): String {
        val trimmed = input.trim()
        require(!trimmed.endsWith("..")) { "Hostname must not end with multiple dots" }
        val value = trimmed.removeSuffix(".")
        require(value.isNotEmpty()) { "Hostname is empty" }
        require(!value.contains('/') && !value.contains('@') && !value.any(Char::isWhitespace)) {
            "Enter a hostname only; do not include a scheme, path, credentials, or spaces"
        }
        require(!IpValidator.isValidIp(value)) { "This field expects a hostname, not an IP address" }
        val ascii = IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        require(ascii.length <= 253) { "Hostname is too long" }
        require(ascii.split('.').all { it.isNotEmpty() && it.length <= 63 }) { "Invalid hostname label" }
        return ascii
    }
}
