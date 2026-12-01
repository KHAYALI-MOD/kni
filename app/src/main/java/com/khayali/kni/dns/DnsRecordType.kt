package com.khayali.kni.dns

enum class DnsRecordType(val code: Int, val label: String) {
    A(1, "A"), NS(2, "NS"), CNAME(5, "CNAME"), SOA(6, "SOA"),
    PTR(12, "PTR"), MX(15, "MX"), TXT(16, "TXT"), AAAA(28, "AAAA"),
    SRV(33, "SRV"), SVCB(64, "SVCB"), HTTPS(65, "HTTPS"), CAA(257, "CAA");

    companion object {
        fun fromCode(code: Int): DnsRecordType? = entries.firstOrNull { it.code == code }
        fun displayName(code: Int): String = fromCode(code)?.label ?: "TYPE$code"
    }
}

data class DnsResourceRecord(val name: String, val type: Int, val ttlSeconds: Long, val value: String) {
    val typeName: String get() = DnsRecordType.displayName(type)
}

data class DnsWireResponse(
    val id: Int,
    val responseCode: Int,
    val truncated: Boolean,
    val authoritative: Boolean,
    val recursionAvailable: Boolean,
    val authenticatedData: Boolean,
    val answers: List<DnsResourceRecord>,
    val minimumTtlSeconds: Long?,
) {
    val responseCodeName: String
        get() = when (responseCode) {
            0 -> "NOERROR"; 1 -> "FORMERR"; 2 -> "SERVFAIL"
            3 -> "NXDOMAIN"; 4 -> "NOTIMP"; 5 -> "REFUSED"
            else -> "RCODE_$responseCode"
        }
}

data class DnsWireQuery(val id: Int, val bytes: ByteArray)
