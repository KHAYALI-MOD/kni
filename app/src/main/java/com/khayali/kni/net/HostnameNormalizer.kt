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
        require(!value.contains('*')) { "Wildcard is allowed only as the complete leftmost label '*.'" }
        require(!IpValidator.isValidIp(value)) { "This field expects a hostname, not an IP address" }
        return normalizeAscii(value)
    }

    fun normalizePattern(input: String): String {
        val trimmed = input.trim()
        if (!trimmed.startsWith("*.")) {
            require(!trimmed.contains('*')) { "Wildcard is allowed only as the complete leftmost label '*.'" }
            return normalize(trimmed)
        }
        val suffixInput = trimmed.removePrefix("*.")
        require(!suffixInput.contains('*')) { "Only one leading wildcard label is supported" }
        val suffix = normalize(suffixInput)
        require(suffix.contains('.')) { "Wildcard suffix must contain at least two hostname labels" }
        return "*.$suffix"
    }

    fun wildcardMatches(hostnameInput: String, patternInput: String): Boolean {
        val hostname = normalize(hostnameInput)
        val pattern = normalizePattern(patternInput)
        if (!pattern.startsWith("*.")) return hostname == pattern
        val suffix = pattern.removePrefix("*.")
        return hostname.length > suffix.length + 1 && hostname.endsWith(".$suffix")
    }

    private fun normalizeAscii(value: String): String {
        val ascii = IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        require(ascii.length <= 253) { "Hostname is too long" }
        require(ascii.split('.').all { it.isNotEmpty() && it.length <= 63 }) { "Invalid hostname label" }
        return ascii
    }
}
