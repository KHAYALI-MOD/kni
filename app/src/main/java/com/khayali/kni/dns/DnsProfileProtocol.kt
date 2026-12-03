package com.khayali.kni.dns

enum class DnsProfileProtocol(val label: String, val defaultPort: Int) {
    SYSTEM("System DNS", 0),
    UDP("DNS over UDP", 53),
    TCP("DNS over TCP", 53),
    DOT("DNS over TLS", 853),
    DOH("DNS over HTTPS (RFC 8484)", 443);

    companion object {
        fun fromValue(value: String): DnsProfileProtocol =
            entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}
