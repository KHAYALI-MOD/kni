package com.khayali.kni.dns

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.IDN
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.ThreadLocalRandom

/** DNS wire encoder/decoder for standard RFC 1035 messages and common resource records. */
object DnsWireCodec {
    private const val HEADER_LENGTH = 12
    private const val FLAG_QR = 0x8000
    private const val FLAG_TC = 0x0200
    private const val FLAG_AA = 0x0400
    private const val FLAG_RA = 0x0080
    private const val FLAG_AD = 0x0020

    fun createQuery(queryName: String, queryType: Int, dnssecRequested: Boolean = false): DnsWireQuery {
        require(queryType in 1..65535) { "DNS query type must be between 1 and 65535" }
        val name = normalizeQueryName(queryName)
        val id = ThreadLocalRandom.current().nextInt(0, 65536)
        val bytes = ByteArrayOutputStream(512)
        DataOutputStream(bytes).use { out ->
            out.writeShort(id)
            out.writeShort(0x0100) // RD=1
            out.writeShort(1) // QDCOUNT
            out.writeShort(0) // ANCOUNT
            out.writeShort(0) // NSCOUNT
            out.writeShort(if (dnssecRequested) 1 else 0) // ARCOUNT
            writeName(out, name)
            out.writeShort(queryType)
            out.writeShort(1) // IN
            if (dnssecRequested) {
                out.writeByte(0)
                out.writeShort(41) // OPT
                out.writeShort(1232)
                out.writeInt(0x00008000) // DO bit
                out.writeShort(0)
            }
        }
        return DnsWireQuery(id, bytes.toByteArray())
    }

    fun parseResponse(message: ByteArray, expectedId: Int? = null): DnsWireResponse {
        require(message.size >= HEADER_LENGTH) { "DNS response is shorter than the 12-byte header" }
        val id = readU16(message, 0)
        if (expectedId != null && id != expectedId) throw IllegalArgumentException("DNS transaction ID mismatch")
        val flags = readU16(message, 2)
        require(flags and FLAG_QR != 0) { "DNS message is not a response" }

        val questionCount = readU16(message, 4)
        val answerCount = readU16(message, 6)
        val authorityCount = readU16(message, 8)
        val additionalCount = readU16(message, 10)
        require(questionCount <= 64 && answerCount <= 512 && authorityCount <= 512 && additionalCount <= 512) {
            "DNS section count exceeds parser limits"
        }

        var cursor = HEADER_LENGTH
        repeat(questionCount) {
            val question = readName(message, cursor)
            cursor = question.nextOffset
            ensureAvailable(message, cursor, 4)
            cursor += 4
        }

        val answers = mutableListOf<DnsResourceRecord>()
        cursor = parseResourceRecords(message, cursor, answerCount, answers)
        cursor = parseResourceRecords(message, cursor, authorityCount, null)
        parseResourceRecords(message, cursor, additionalCount, null)

        return DnsWireResponse(
            id = id,
            responseCode = flags and 0x000f,
            truncated = flags and FLAG_TC != 0,
            authoritative = flags and FLAG_AA != 0,
            recursionAvailable = flags and FLAG_RA != 0,
            authenticatedData = flags and FLAG_AD != 0,
            answers = answers,
            minimumTtlSeconds = answers.filter { it.ttlSeconds > 0 }.minOfOrNull { it.ttlSeconds },
        )
    }

    fun normalizeQueryName(input: String): String {
        val trimmed = input.trim().trimEnd('.')
        require(trimmed.isNotEmpty()) { "DNS query name is empty" }
        require(!trimmed.any { it.isWhitespace() || it == '/' || it == '@' }) {
            "DNS query name contains invalid characters"
        }
        val labels = trimmed.split('.')
        val asciiLabels = labels.map { label ->
            val serviceLabel = label.startsWith("_")
            val inputLabel = if (serviceLabel) label.substring(1) else label
            require(inputLabel.isNotEmpty()) { "DNS query name contains an empty label" }
            val asciiLabel = IDN.toASCII(inputLabel, IDN.USE_STD3_ASCII_RULES)
                .lowercase(Locale.ROOT)
            val outputLabel = if (serviceLabel) "_$asciiLabel" else asciiLabel
            require(outputLabel.length <= 63) { "DNS label exceeds 63 characters" }
            outputLabel
        }
        val ascii = asciiLabels.joinToString(".")
        require(ascii.length <= 253) { "DNS query name exceeds 253 characters" }
        return ascii
    }

    private fun parseResourceRecords(
        data: ByteArray,
        start: Int,
        count: Int,
        output: MutableList<DnsResourceRecord>?,
    ): Int {
        var cursor = start
        repeat(count) {
            val owner = readName(data, cursor)
            cursor = owner.nextOffset
            ensureAvailable(data, cursor, 10)
            val type = readU16(data, cursor)
            val recordClass = readU16(data, cursor + 2)
            val ttl = readU32(data, cursor + 4)
            val length = readU16(data, cursor + 8)
            cursor += 10
            ensureAvailable(data, cursor, length)
            val end = cursor + length
            if (output != null && recordClass == 1) {
                output += DnsResourceRecord(owner.name, type, ttl, decodeRdata(data, cursor, end, type))
            }
            cursor = end
        }
        return cursor
    }

    private fun decodeRdata(data: ByteArray, start: Int, end: Int, type: Int): String = when (type) {
        1 -> {
            require(end - start == 4) { "Invalid A record length" }
            (start until end).joinToString(".") { (data[it].toInt() and 0xff).toString() }
        }
        28 -> {
            require(end - start == 16) { "Invalid AAAA record length" }
            java.net.Inet6Address.getByAddress(null, data.copyOfRange(start, end), -1).hostAddress
        }
        2, 5, 12 -> readName(data, start).name
        15 -> {
            require(end - start >= 3) { "Invalid MX record length" }
            val preference = readU16(data, start)
            "$preference ${readRdataName(data, start + 2, end)}"
        }
        16 -> decodeTxt(data, start, end)
        33 -> {
            require(end - start >= 7) { "Invalid SRV record length" }
            val priority = readU16(data, start)
            val weight = readU16(data, start + 2)
            val port = readU16(data, start + 4)
            "$priority $weight $port ${readRdataName(data, start + 6, end)}"
        }
        6 -> {
            val mname = readName(data, start)
            val rname = readName(data, mname.nextOffset)
            val numbers = rname.nextOffset
            ensureRange(end, numbers, 20)
            val serial = readU32(data, numbers)
            val refresh = readU32(data, numbers + 4)
            val retry = readU32(data, numbers + 8)
            val expire = readU32(data, numbers + 12)
            val minimum = readU32(data, numbers + 16)
            "${mname.name} ${rname.name} $serial $refresh $retry $expire $minimum"
        }
        257 -> {
            require(end - start >= 2) { "Invalid CAA record length" }
            val flags = data[start].toInt() and 0xff
            val tagLength = data[start + 1].toInt() and 0xff
            ensureRange(end, start + 2, tagLength)
            val tag = String(data, start + 2, tagLength, StandardCharsets.US_ASCII)
            val value = String(data, start + 2 + tagLength, end - start - 2 - tagLength, StandardCharsets.UTF_8)
            "$flags $tag $value"
        }
        64, 65 -> {
            require(end - start >= 3) { "Invalid SVCB/HTTPS record length" }
            val priority = readU16(data, start)
            val target = readName(data, start + 2)
            val params = if (target.nextOffset < end) {
                data.copyOfRange(target.nextOffset, end).joinToString("") { "%02x".format(it.toInt() and 0xff) }
            } else ""
            if (params.isEmpty()) "$priority ${target.name}" else "$priority ${target.name} params=$params"
        }
        else -> data.copyOfRange(start, end).joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun readRdataName(data: ByteArray, start: Int, end: Int): String {
        val decoded = readName(data, start)
        require(decoded.nextOffset <= end) { "DNS name exceeds resource-data length" }
        return decoded.name
    }

    private fun decodeTxt(data: ByteArray, start: Int, end: Int): String {
        val values = mutableListOf<String>()
        var cursor = start
        while (cursor < end) {
            val length = data[cursor].toInt() and 0xff
            cursor++
            ensureRange(end, cursor, length)
            values += String(data, cursor, length, StandardCharsets.UTF_8)
            cursor += length
        }
        return values.joinToString(" ")
    }

    private data class NameResult(val name: String, val nextOffset: Int)

    private fun readName(data: ByteArray, start: Int): NameResult {
        require(start in data.indices) { "DNS name offset is out of range" }
        var cursor = start
        var nextOffset = -1
        var jumps = 0
        val visited = HashSet<Int>()
        val labels = mutableListOf<String>()

        while (true) {
            require(cursor in data.indices) { "DNS name exceeds message length" }
            val length = data[cursor].toInt() and 0xff
            when {
                length == 0 -> {
                    if (nextOffset < 0) nextOffset = cursor + 1
                    break
                }
                (length and 0xc0) == 0xc0 -> {
                    ensureAvailable(data, cursor, 2)
                    val pointer = ((length and 0x3f) shl 8) or (data[cursor + 1].toInt() and 0xff)
                    require(pointer < data.size) { "DNS compression pointer is out of range" }
                    require(visited.add(pointer) && ++jumps <= 32) { "DNS compression pointer loop detected" }
                    if (nextOffset < 0) nextOffset = cursor + 2
                    cursor = pointer
                }
                (length and 0xc0) != 0 -> throw IllegalArgumentException("Unsupported DNS label encoding")
                else -> {
                    require(length <= 63) { "DNS label exceeds 63 bytes" }
                    ensureAvailable(data, cursor + 1, length)
                    labels += String(data, cursor + 1, length, StandardCharsets.ISO_8859_1)
                    cursor += length + 1
                    require(labels.size <= 127) { "DNS name has too many labels" }
                }
            }
        }
        return NameResult(labels.joinToString("."), nextOffset)
    }

    private fun writeName(out: DataOutputStream, name: String) {
        name.split('.').forEach { label ->
            val bytes = label.toByteArray(StandardCharsets.US_ASCII)
            require(bytes.isNotEmpty() && bytes.size <= 63) { "Invalid DNS label length" }
            out.writeByte(bytes.size)
            out.write(bytes)
        }
        out.writeByte(0)
    }

    private fun readU16(data: ByteArray, offset: Int): Int {
        ensureAvailable(data, offset, 2)
        return ((data[offset].toInt() and 0xff) shl 8) or (data[offset + 1].toInt() and 0xff)
    }

    private fun readU32(data: ByteArray, offset: Int): Long {
        ensureAvailable(data, offset, 4)
        return ((data[offset].toLong() and 0xff) shl 24) or
            ((data[offset + 1].toLong() and 0xff) shl 16) or
            ((data[offset + 2].toLong() and 0xff) shl 8) or
            (data[offset + 3].toLong() and 0xff)
    }

    private fun ensureAvailable(data: ByteArray, offset: Int, count: Int) {
        require(offset >= 0 && count >= 0 && offset <= data.size - count) { "DNS message is truncated" }
    }

    private fun ensureRange(end: Int, offset: Int, count: Int) {
        require(offset >= 0 && count >= 0 && offset <= end - count) { "DNS resource record data is truncated" }
    }
}
