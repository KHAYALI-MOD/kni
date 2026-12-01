package com.khayali.kni.proxy

import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Http1CodecTest {
    @Test fun parsesIpv4AuthorityWithPort() {
        assertEquals(HostPort("api.example.com", 8081), Http1Codec.parseHostPort("api.example.com:8081", 80))
    }

    @Test fun parsesBracketedIpv6Authority() {
        assertEquals(HostPort("2001:db8::1", 443), Http1Codec.parseHostPort("[2001:db8::1]:443", 80))
    }

    @Test fun appliesDefaultPortWhenMissing() {
        assertEquals(HostPort("api.example.com", 443), Http1Codec.parseHostPort("api.example.com", 443))
    }

    @Test fun parsesHttpHeadersWithoutLosingDuplicates() {
        val bytes = "GET /a HTTP/1.1\r\nHost: example.com\r\nX-Test: one\r\nX-Test: two\r\n\r\n"
            .toByteArray(Charsets.ISO_8859_1)
        val head = Http1Codec.readHead(BufferedInputStream(ByteArrayInputStream(bytes)))
        assertEquals("GET /a HTTP/1.1", head.startLine)
        assertEquals(listOf("one", "two"), head.headers.filter { it.lowerName == "x-test" }.map { it.value })
    }

    @Test fun streamsChunkedBodyAndKeepsWireFraming() {
        val wire = "4\r\nWiki\r\n5\r\npedia\r\n0\r\n\r\n".toByteArray(Charsets.ISO_8859_1)
        val input = ByteArrayInputStream(wire)
        val output = ByteArrayOutputStream()
        val capture = CaptureBuffer()
        val count = Http1Codec.copyBody(input, output, BodyFraming.Chunked, capture)
        assertEquals(9L, count)
        assertTrue(output.toByteArray().contentEquals(wire))
    }

    @Test fun rejectsLineFeedWithoutCarriageReturn() {
        val error = runCatching {
            Http1Codec.readLine(ByteArrayInputStream("GET / HTTP/1.1\n".toByteArray(Charsets.ISO_8859_1)))
        }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test fun rejectsUnterminatedLineAtEndOfStream() {
        val error = runCatching {
            Http1Codec.readLine(ByteArrayInputStream("GET / HTTP/1.1".toByteArray(Charsets.ISO_8859_1)))
        }.exceptionOrNull()
        assertTrue(error is java.io.EOFException)
    }

    @Test fun rejectsMalformedAndDuplicateChunkedTransferEncoding() {
        val malformed = HttpHead(
            "POST / HTTP/1.1",
            listOf(HttpHeader("Transfer-Encoding", "gzip,,chunked")),
        )
        val duplicate = HttpHead(
            "POST / HTTP/1.1",
            listOf(HttpHeader("Transfer-Encoding", "chunked, chunked")),
        )
        assertTrue(runCatching { Http1Codec.validateBodyFraming(malformed) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { Http1Codec.validateBodyFraming(duplicate) }.exceptionOrNull() is IllegalArgumentException)
    }

}