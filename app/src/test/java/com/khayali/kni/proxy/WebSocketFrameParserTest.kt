package com.khayali.kni.proxy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebSocketFrameParserTest {
    @Test
    fun parsesMaskedClientTextAndUnmaskedServerText() {
        val client = frame(fin = true, opcode = 1, payload = "hello".toByteArray(), masked = true)
        val server = frame(fin = true, opcode = 1, payload = "world".toByteArray(), masked = false)

        val capture = WebSocketFrameParser.parse(client, server)

        assertEquals("PARSED", capture.status)
        assertEquals(2, capture.frames.size)
        assertEquals("CLIENT_TO_SERVER", capture.messages[0].direction)
        assertEquals("hello", capture.messages[0].text)
        assertEquals("SERVER_TO_CLIENT", capture.messages[1].direction)
        assertEquals("world", capture.messages[1].text)
    }

    @Test
    fun reassemblesFragmentedTextMessageAcrossContinuationFrames() {
        val first = frame(fin = false, opcode = 1, payload = "hel".toByteArray(), masked = true)
        val last = frame(fin = true, opcode = 0, payload = "lo".toByteArray(), masked = true)

        val capture = WebSocketFrameParser.parse(first + last, null)

        assertEquals(2, capture.frames.size)
        assertEquals(1, capture.messages.size)
        assertEquals("hello", capture.messages.single().text)
        assertTrue(capture.messages.single().fragmented)
        assertFalse(capture.messages.single().truncated)
    }

    @Test
    fun recordsPingPongAndCloseControlFrames() {
        val bytes = frame(true, 9, "p".toByteArray(), true) +
            frame(true, 10, "p".toByteArray(), false) +
            frame(true, 8, byteArrayOf(3, 0xe8.toByte()), true)

        val capture = WebSocketFrameParser.parse(bytes, null)

        assertEquals(listOf("PING", "PONG", "CLOSE"), capture.frames.map { it.opcodeName })
        assertTrue(capture.messages.isEmpty())
    }

    @Test
    fun parsesExtendedLengthAndBinaryPayload() {
        val payload = ByteArray(126) { (it and 0xff).toByte() }
        val bytes = frame(true, 2, payload, true)

        val capture = WebSocketFrameParser.parse(bytes, null)

        assertEquals(126L, capture.frames.single().payloadLength)
        assertEquals("BINARY", capture.messages.single().opcodeName)
        assertTrue(capture.messages.single().base64!!.isNotEmpty())
    }

    @Test
    fun flagsIncompleteCaptureInsteadOfInventingFrameData() {
        val partial = byteArrayOf(0x81.toByte(), 0x85.toByte(), 1, 2)
        val capture = WebSocketFrameParser.parse(partial, null, clientPreviewTruncated = true)

        assertEquals("NO_COMPLETE_FRAMES", capture.status)
        assertTrue(capture.frames.isEmpty())
        assertTrue(capture.warnings.isNotEmpty())
    }

    @Test
    fun flagsCompressedAndUnexpectedReservedBits() {
        val compressed = frame(true, 1, "compressed".toByteArray(), true, rsv1 = true)
        val capture = WebSocketFrameParser.parse(compressed, null)

        assertTrue(capture.frames.single().rsv1)
        assertTrue(capture.messages.single().compressed)
        assertNull(capture.messages.single().text)
        assertTrue(capture.messages.single().base64!!.isNotEmpty())
    }

    private fun frame(
        fin: Boolean,
        opcode: Int,
        payload: ByteArray,
        masked: Boolean,
        rsv1: Boolean = false,
    ): ByteArray {
        val first = (if (fin) 0x80 else 0) or (if (rsv1) 0x40 else 0) or opcode
        val maskFlag = if (masked) 0x80 else 0
        val out = ArrayList<Byte>()
        out += first.toByte()
        when {
            payload.size < 126 -> out += (maskFlag or payload.size).toByte()
            payload.size <= 0xffff -> {
                out += (maskFlag or 126).toByte()
                out += (payload.size ushr 8).toByte()
                out += payload.size.toByte()
            }
            else -> throw IllegalArgumentException("Test frame payload too large")
        }
        val mask = byteArrayOf(0x11, 0x22, 0x33, 0x44)
        if (masked) out.addAll(mask.toList())
        payload.forEachIndexed { index, value ->
            out += if (masked) (value.toInt() xor (mask[index and 3].toInt() and 0xff)).toByte() else value
        }
        return out.toByteArray()
    }
}
