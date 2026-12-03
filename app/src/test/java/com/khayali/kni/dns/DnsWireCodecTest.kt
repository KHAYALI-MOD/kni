package com.khayali.kni.dns

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsWireCodecTest {
    @Test
    fun createsAQueryWithRecursionDesiredAndOneQuestion() {
        val query = DnsWireCodec.createQuery("Example.COM", DnsRecordType.A.code)
        assertEquals(0x0100, readU16(query.bytes, 2))
        assertEquals(1, readU16(query.bytes, 4))
        assertEquals(0, readU16(query.bytes, 6))
        assertTrue(query.bytes.size > 12)
    }

    @Test
    fun dnssecQueryAddsEdnsOptAndDoBit() {
        val query = DnsWireCodec.createQuery("example.com", DnsRecordType.AAAA.code, true)
        assertEquals(1, readU16(query.bytes, 10))
        assertTrue(query.bytes.toList().windowed(4).any {
            it[0] == 0.toByte() &&
                it[1] == 0.toByte() &&
                it[2] == 0x80.toByte() &&
                it[3] == 0.toByte()
        })
    }

    @Test
    fun acceptsServiceLabelsUsedBySrvAndAcmeQueries() {
        assertEquals(
            "_sip._tcp.example.com",
            DnsWireCodec.normalizeQueryName("_SIP._TCP.Example.COM"),
        )
        assertEquals(
            "_acme-challenge.example.com",
            DnsWireCodec.normalizeQueryName("_ACME-CHALLENGE.Example.com"),
        )
    }

    @Test
    fun parsesCompressedAAnswerAndTtl() {
        val query = DnsWireCodec.createQuery("example.com", DnsRecordType.A.code)
        val response = responseFor(query, DnsRecordType.A.code, 120, byteArrayOf(93, 184.toByte(), 216.toByte(), 34))
        val parsed = DnsWireCodec.parseResponse(response, query.id)

        assertEquals("NOERROR", parsed.responseCodeName)
        assertEquals(1, parsed.answers.size)
        assertEquals("example.com", parsed.answers[0].name)
        assertEquals("93.184.216.34", parsed.answers[0].value)
        assertEquals(120L, parsed.minimumTtlSeconds)
    }

    @Test
    fun parsesAaaaAnswer() {
        val query = DnsWireCodec.createQuery("ipv6.example.com", DnsRecordType.AAAA.code)
        val rdata = byteArrayOf(
            0x20, 0x01, 0x0d, 0xb8.toByte(), 0, 0, 0, 0,
            0, 0, 0, 0, 0, 0, 0, 1,
        )
        val parsed = DnsWireCodec.parseResponse(
            responseFor(query, DnsRecordType.AAAA.code, 90, rdata),
            query.id,
        )
        assertTrue(com.khayali.kni.net.IpValidator.isValidIp(parsed.answers.single().value))
        assertEquals(16, com.khayali.kni.net.IpValidator.parseNumeric(parsed.answers.single().value).address.size)
        assertEquals(90L, parsed.minimumTtlSeconds)
    }

    @Test
    fun parsesCompressedCnameTarget() {
        val query = DnsWireCodec.createQuery("www.example.com", DnsRecordType.CNAME.code)
        val rdata = byteArrayOf(5, 'a'.code.toByte(), 'l'.code.toByte(), 'i'.code.toByte(), 'a'.code.toByte(), 's'.code.toByte(), 0xc0.toByte(), 16)
        val parsed = DnsWireCodec.parseResponse(
            responseFor(query, DnsRecordType.CNAME.code, 300, rdata),
            query.id,
        )
        assertEquals("alias.example.com", parsed.answers.single().value)
    }

    @Test
    fun preservesNxdomainAndAuthenticatedDataFlag() {
        val query = DnsWireCodec.createQuery("missing.example.com", DnsRecordType.A.code)
        val bytes = query.bytes.copyOf()
        writeU16(bytes, 2, 0x81a3) // QR, RD, RA, AD, NXDOMAIN
        writeU16(bytes, 6, 0)
        val parsed = DnsWireCodec.parseResponse(bytes, query.id)
        assertEquals(3, parsed.responseCode)
        assertEquals("NXDOMAIN", parsed.responseCodeName)
        assertTrue(parsed.authenticatedData)
        assertTrue(parsed.recursionAvailable)
    }

    @Test
    fun rejectsMismatchedTransactionIdAndTruncatedHeader() {
        val query = DnsWireCodec.createQuery("example.com", DnsRecordType.A.code)
        val response = responseFor(query, DnsRecordType.A.code, 1, byteArrayOf(1, 2, 3, 4))
        assertTrue(runCatching { DnsWireCodec.parseResponse(response, (query.id + 1) and 0xffff) }.isFailure)
        assertTrue(runCatching { DnsWireCodec.parseResponse(byteArrayOf(1, 2, 3)) }.isFailure)
    }

    @Test
    fun rejectsCompressionPointerLoop() {
        val bytes = ByteArray(24)
        writeU16(bytes, 0, 0x1234)
        writeU16(bytes, 2, 0x8180)
        writeU16(bytes, 6, 1)
        bytes[12] = 0xc0.toByte()
        bytes[13] = 12
        writeU16(bytes, 14, DnsRecordType.A.code)
        writeU16(bytes, 16, 1)
        writeU32(bytes, 18, 60)
        writeU16(bytes, 22, 4)
        assertTrue(runCatching { DnsWireCodec.parseResponse(bytes, 0x1234) }.isFailure)
    }

    private fun responseFor(
        query: DnsWireQuery,
        type: Int,
        ttl: Long,
        rdata: ByteArray,
    ): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { out ->
            out.writeShort(query.id)
            out.writeShort(0x8180)
            out.writeShort(1)
            out.writeShort(1)
            out.writeShort(0)
            out.writeShort(0)
            out.write(query.bytes.copyOfRange(12, query.bytes.size))
            out.writeShort(0xc00c)
            out.writeShort(type)
            out.writeShort(1)
            out.writeInt(ttl.toInt())
            out.writeShort(rdata.size)
            out.write(rdata)
        }
        return output.toByteArray()
    }

    private fun readU16(bytes: ByteArray, offset: Int): Int =
        ((bytes[offset].toInt() and 0xff) shl 8) or (bytes[offset + 1].toInt() and 0xff)

    private fun writeU16(bytes: ByteArray, offset: Int, value: Int) {
        bytes[offset] = (value ushr 8).toByte()
        bytes[offset + 1] = value.toByte()
    }

    private fun writeU32(bytes: ByteArray, offset: Int, value: Long) {
        bytes[offset] = (value ushr 24).toByte()
        bytes[offset + 1] = (value ushr 16).toByte()
        bytes[offset + 2] = (value ushr 8).toByte()
        bytes[offset + 3] = value.toByte()
    }
}
