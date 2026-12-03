package com.khayali.kni.proxy

import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotNull
import org.junit.Test

class TlsClientHelloParserTest {
    @Test
    fun extractsSniAlpnVersionsAndCipherSuites() {
        val parsed = TlsClientHelloParser.parse(clientHelloRecords(fragmentAt = Int.MAX_VALUE))
        assertNotNull(parsed)
        assertEquals("api.example.test", parsed?.serverName)
        assertEquals("h2, http/1.1", parsed?.alpnProtocols)
        assertEquals("TLS 1.3, TLS 1.2", parsed?.versions)
        assertEquals("0x1301, 0x1302", parsed?.cipherSuites)
    }

    @Test
    fun reassemblesClientHelloSplitAcrossTlsRecords() {
        val parsed = TlsClientHelloParser.parse(clientHelloRecords(fragmentAt = 19))
        assertNotNull(parsed)
        assertEquals("api.example.test", parsed?.serverName)
        assertEquals("h2, http/1.1", parsed?.alpnProtocols)
    }

    @Test
    fun returnsNullForNonTlsAndIncompleteRecords() {
        assertNull(TlsClientHelloParser.parse("GET / HTTP/1.1\r\n".toByteArray()))
        val incomplete = byteArrayOf(22, 3, 1, 0, 20, 1, 0, 0, 30)
        assertNull(TlsClientHelloParser.parse(incomplete))
    }

    @Test
    fun returnsNullForMalformedHandshakeType() {
        val record = byteArrayOf(22, 3, 1, 0, 4, 2, 0, 0, 0)
        assertNull(TlsClientHelloParser.parse(record))
    }

    private fun clientHelloRecords(fragmentAt: Int): ByteArray {
        val host = "api.example.test".toByteArray(Charsets.US_ASCII)
        val sniEntry = byteArrayOf(0) + u16(host.size) + host
        val sniList = u16(sniEntry.size) + sniEntry
        val sniExtension = extension(0, sniList)

        val alpnEntries = byteArrayOf(2) + "h2".toByteArray() +
            byteArrayOf(8) + "http/1.1".toByteArray()
        val alpnExtension = extension(16, u16(alpnEntries.size) + alpnEntries)
        val supported = byteArrayOf(4, 3, 4, 3, 3)
        val versionExtension = extension(43, supported)
        val extensions = sniExtension + alpnExtension + versionExtension

        val body = byteArrayOf(3, 3) + ByteArray(32) +
            byteArrayOf(0) +
            byteArrayOf(0, 4, 0x13, 0x01, 0x13, 0x02) +
            byteArrayOf(1, 0) +
            u16(extensions.size) + extensions
        val handshake = byteArrayOf(1) + u24(body.size) + body

        if (fragmentAt >= handshake.size) return record(handshake)
        val first = handshake.copyOfRange(0, fragmentAt)
        val second = handshake.copyOfRange(fragmentAt, handshake.size)
        return record(first) + record(second)
    }

    private fun extension(type: Int, data: ByteArray): ByteArray = u16(type) + u16(data.size) + data

    private fun record(fragment: ByteArray): ByteArray =
        byteArrayOf(22, 3, 1) + u16(fragment.size) + fragment

    private fun u16(value: Int): ByteArray =
        byteArrayOf((value ushr 8).toByte(), value.toByte())

    private fun u24(value: Int): ByteArray =
        byteArrayOf((value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
}
