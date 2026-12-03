package com.khayali.kni.proxy

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

internal data class WebSocketFrame(
    val direction: String,
    val fin: Boolean,
    val opcode: Int,
    val opcodeName: String,
    val masked: Boolean,
    val rsv1: Boolean,
    val payloadLength: Long,
    val payloadPreview: String,
    val payloadEncoding: String,
    val complete: Boolean,
    val warning: String? = null,
)

internal data class WebSocketMessage(
    val direction: String,
    val opcodeName: String,
    val text: String?,
    val base64: String?,
    val hex: String?,
    val fragmented: Boolean,
    val compressed: Boolean,
    val truncated: Boolean,
)

internal data class WebSocketCapture(
    val status: String,
    val frames: List<WebSocketFrame>,
    val messages: List<WebSocketMessage>,
    val warnings: List<String>,
) {
    fun toJson(): String = buildString {
        append("{\"status\":").append(jsonString(status))
        append(",\"frames\":[")
        frames.forEachIndexed { index, frame ->
            if (index > 0) append(',')
            append("{\"direction\":").append(jsonString(frame.direction))
            append(",\"fin\":").append(frame.fin)
            append(",\"opcode\":").append(frame.opcode)
            append(",\"opcodeName\":").append(jsonString(frame.opcodeName))
            append(",\"masked\":").append(frame.masked)
            append(",\"rsv1\":").append(frame.rsv1)
            append(",\"payloadLength\":").append(frame.payloadLength)
            append(",\"payloadPreview\":").append(jsonString(frame.payloadPreview))
            append(",\"payloadEncoding\":").append(jsonString(frame.payloadEncoding))
            append(",\"complete\":").append(frame.complete)
            append(",\"warning\":").append(frame.warning?.let(::jsonString) ?: "null")
            append('}')
        }
        append("],\"messages\":[")
        messages.forEachIndexed { index, message ->
            if (index > 0) append(',')
            append("{\"direction\":").append(jsonString(message.direction))
            append(",\"opcodeName\":").append(jsonString(message.opcodeName))
            append(",\"text\":").append(message.text?.let(::jsonString) ?: "null")
            append(",\"base64\":").append(message.base64?.let(::jsonString) ?: "null")
            append(",\"hex\":").append(message.hex?.let(::jsonString) ?: "null")
            append(",\"fragmented\":").append(message.fragmented)
            append(",\"compressed\":").append(message.compressed)
            append(",\"truncated\":").append(message.truncated)
            append('}')
        }
        append("],\"warnings\":[")
        warnings.forEachIndexed { index, warning ->
            if (index > 0) append(',')
            append(jsonString(warning))
        }
        append("]}")
    }

    companion object {
        private fun jsonString(value: String): String = buildString {
            append('"')
            value.forEach { ch ->
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\b' -> append("\\b")
                    '\u000c' -> append("\\f")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> if (ch.code < 0x20) append("\\u%04x".format(Locale.ROOT, ch.code)) else append(ch)
                }
            }
            append('"')
        }
    }
}

internal object WebSocketFrameParser {
    private const val MAX_FRAMES = 128
    private const val MAX_MESSAGES = 64
    private const val MAX_MESSAGE_BYTES = 4 * 1024
    private const val MAX_TEXT_CHARS = 4 * 1024
    private const val MAX_HEX_CHARS = 256

    fun parse(
        clientToServer: ByteArray?,
        serverToClient: ByteArray?,
        clientPreviewTruncated: Boolean = false,
        serverPreviewTruncated: Boolean = false,
    ): WebSocketCapture {
        val frames = mutableListOf<WebSocketFrame>()
        val messages = mutableListOf<WebSocketMessage>()
        val warnings = mutableListOf<String>()
        var incomplete = false

        listOf(
            "CLIENT_TO_SERVER" to (clientToServer ?: byteArrayOf()),
            "SERVER_TO_CLIENT" to (serverToClient ?: byteArrayOf()),
        ).forEach { (direction, bytes) ->
            val result = parseDirection(direction, bytes, frames, messages, warnings)
            if (result) incomplete = true
        }

        if (clientPreviewTruncated || serverPreviewTruncated) {
            incomplete = true
            warnings += "CaptureBuffer preview limit reached; additional WebSocket bytes are not represented."
        }
        val status = when {
            frames.isNotEmpty() && !incomplete -> "PARSED"
            frames.isNotEmpty() -> "PARTIAL_CAPTURE"
            (clientToServer == null || clientToServer.isEmpty()) &&
                (serverToClient == null || serverToClient.isEmpty()) -> "NO_FRAME_DATA"
            else -> "NO_COMPLETE_FRAMES"
        }
        return WebSocketCapture(status, frames, messages, warnings.distinct().take(32))
    }

    private fun parseDirection(
        direction: String,
        bytes: ByteArray,
        frames: MutableList<WebSocketFrame>,
        messages: MutableList<WebSocketMessage>,
        warnings: MutableList<String>,
    ): Boolean {
        var offset = 0
        var incomplete = false
        var fragmentedOpcode: Int? = null
        var fragmentedCompressed = false
        var fragmentTruncated = false
        val fragmentPayload = ByteArrayOutputStream()

        while (offset < bytes.size && frames.size < MAX_FRAMES) {
            val start = offset
            if (bytes.size - offset < 2) {
                incomplete = true
                warnings += "$direction: incomplete frame header."
                break
            }
            val first = u8(bytes, offset++)
            val second = u8(bytes, offset++)
            val fin = (first and 0x80) != 0
            val rsv1 = (first and 0x40) != 0
            val rsv2 = (first and 0x20) != 0
            val rsv3 = (first and 0x10) != 0
            val opcode = first and 0x0f
            val masked = (second and 0x80) != 0
            val marker = second and 0x7f

            var payloadLength = marker.toLong()
            if (marker == 126) {
                if (bytes.size - offset < 2) {
                    incomplete = true
                    warnings += "$direction: incomplete 16-bit payload length."
                    break
                }
                payloadLength = u16(bytes, offset).toLong()
                offset += 2
            } else if (marker == 127) {
                if (bytes.size - offset < 8) {
                    incomplete = true
                    warnings += "$direction: incomplete 64-bit payload length."
                    break
                }
                if ((u8(bytes, offset) and 0x80) != 0) {
                    incomplete = true
                    warnings += "$direction: invalid 64-bit payload length with high bit set."
                    break
                }
                payloadLength = u64Bounded(bytes, offset)
                offset += 8
            }

            if (payloadLength > Int.MAX_VALUE.toLong()) {
                incomplete = true
                warnings += "$direction: frame length exceeds parser bounds."
                break
            }

            val maskOffset = if (masked) {
                if (bytes.size - offset < 4) {
                    incomplete = true
                    warnings += "$direction: incomplete frame masking key."
                    break
                }
                offset.also { offset += 4 }
            } else {
                -1
            }
            val available = bytes.size - offset
            if (payloadLength > available.toLong()) {
                incomplete = true
                val actual = available.coerceAtLeast(0)
                frames += WebSocketFrame(
                    direction = direction,
                    fin = fin,
                    opcode = opcode,
                    opcodeName = opcodeName(opcode),
                    masked = masked,
                    rsv1 = rsv1,
                    payloadLength = payloadLength,
                    payloadPreview = if (actual > 0) hexPreview(bytes, offset, actual) else "",
                    payloadEncoding = "HEX_PARTIAL",
                    complete = false,
                    warning = "Frame payload is incomplete in the bounded capture preview.",
                )
                warnings += "$direction: frame payload truncated or incomplete."
                break
            }

            val length = payloadLength.toInt()
            val payload = bytes.copyOfRange(offset, offset + length)
            offset += length
            if (masked) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor u8(bytes, maskOffset + (i and 3))).toByte()
                }
            }

            val opcodeLabel = opcodeName(opcode)
            val isControl = opcode >= 8
            var frameWarning: String? = null
            if ((rsv2 || rsv3) && frameWarning == null) frameWarning = "Unexpected RSV2/RSV3 bits."
            if (isControl && (!fin || length > 125)) frameWarning = "Invalid control frame: FIN must be set and payload <= 125 bytes."
            if (opcode !in setOf(0, 1, 2, 8, 9, 10)) frameWarning = "Reserved or unsupported opcode."

            val (preview, encoding) = when {
                opcode == 1 && !rsv1 -> utf8Preview(payload)
                else -> "HEX " + hexPreview(payload, 0, payload.size) to "HEX"
            }
            frames += WebSocketFrame(
                direction, fin, opcode, opcodeLabel, masked, rsv1, payloadLength,
                preview, encoding, complete = true, warning = frameWarning,
            )
            frameWarning?.let { warnings += "$direction: $it" }

            when (opcode) {
                0 -> {
                    if (fragmentedOpcode == null) {
                        warnings += "$direction: unexpected continuation frame."
                    } else {
                        appendBounded(fragmentPayload, payload, MAX_MESSAGE_BYTES).also {
                            if (!it) fragmentTruncated = true
                        }
                        if (fin) {
                            if (messages.size < MAX_MESSAGES) {
                                messages += makeMessage(
                                    direction, fragmentedOpcode!!, fragmentPayload.toByteArray(),
                                    fragmented = true, compressed = fragmentedCompressed,
                                    truncated = fragmentTruncated,
                                )
                            }
                            fragmentedOpcode = null
                            fragmentedCompressed = false
                            fragmentTruncated = false
                            fragmentPayload.reset()
                        }
                    }
                }
                1, 2 -> {
                    if (fragmentedOpcode != null) {
                        warnings += "$direction: new data frame arrived before fragmented message completed."
                        fragmentedOpcode = null
                        fragmentPayload.reset()
                        fragmentTruncated = false
                    }
                    if (fin) {
                        if (messages.size < MAX_MESSAGES) {
                            messages += makeMessage(direction, opcode, payload, false, rsv1, false)
                        }
                    } else {
                        fragmentedOpcode = opcode
                        fragmentedCompressed = rsv1
                        fragmentTruncated = !appendBounded(fragmentPayload, payload, MAX_MESSAGE_BYTES)
                    }
                }
                8, 9, 10 -> Unit // Control frames remain visible in the Frames list.
            }
            if (offset <= start) {
                incomplete = true
                warnings += "$direction: parser stopped to avoid a non-progressing frame."
                break
            }
        }
        if (frames.size >= MAX_FRAMES && offset < bytes.size) {
            incomplete = true
            warnings += "$direction: frame count limit reached."
        }
        if (fragmentedOpcode != null) {
            incomplete = true
            warnings += "$direction: fragmented message has no final continuation frame."
            if (messages.size < MAX_MESSAGES) {
                messages += makeMessage(
                    direction, fragmentedOpcode!!, fragmentPayload.toByteArray(),
                    fragmented = true, compressed = fragmentedCompressed, truncated = true,
                )
            }
        }
        return incomplete
    }

    private fun makeMessage(
        direction: String,
        opcode: Int,
        payload: ByteArray,
        fragmented: Boolean,
        compressed: Boolean,
        truncated: Boolean,
    ): WebSocketMessage {
        val safePayload = payload.copyOf(minOf(payload.size, MAX_MESSAGE_BYTES))
        return if (opcode == 1 && !compressed) {
            val decoded = decodeUtf8(safePayload)
            WebSocketMessage(
                direction = direction,
                opcodeName = "TEXT",
                text = decoded.take(MAX_TEXT_CHARS),
                base64 = null,
                hex = hexPreview(safePayload, 0, minOf(safePayload.size, MAX_HEX_CHARS / 3)),
                fragmented = fragmented,
                compressed = false,
                truncated = truncated || payload.size > MAX_MESSAGE_BYTES || decoded.length > MAX_TEXT_CHARS,
            )
        } else {
            WebSocketMessage(
                direction = direction,
                opcodeName = if (opcode == 1) "TEXT" else "BINARY",
                text = null,
                base64 = Base64.getEncoder().encodeToString(safePayload),
                hex = hexPreview(safePayload, 0, minOf(safePayload.size, MAX_HEX_CHARS / 3)),
                fragmented = fragmented,
                compressed = compressed,
                truncated = truncated || payload.size > MAX_MESSAGE_BYTES,
            )
        }
    }

    private fun appendBounded(output: ByteArrayOutputStream, bytes: ByteArray, max: Int): Boolean {
        val room = (max - output.size()).coerceAtLeast(0)
        val count = minOf(room, bytes.size)
        if (count > 0) output.write(bytes, 0, count)
        return count == bytes.size
    }

    private fun utf8Preview(payload: ByteArray): Pair<String, String> {
        val decoded = decodeUtf8(payload)
        return decoded.take(MAX_TEXT_CHARS) to "UTF-8"
    }

    private fun decodeUtf8(payload: ByteArray): String = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
            .decode(ByteBuffer.wrap(payload))
            .toString()
    } catch (_: Exception) {
        String(payload, StandardCharsets.UTF_8)
    }

    private fun hexPreview(bytes: ByteArray, offset: Int, length: Int): String {
        if (length <= 0) return ""
        return bytes.copyOfRange(offset, offset + minOf(length, MAX_MESSAGE_BYTES))
            .joinToString(" ") { "%02X".format(it) }
    }

    private fun opcodeName(opcode: Int): String = when (opcode) {
        0 -> "CONTINUATION"
        1 -> "TEXT"
        2 -> "BINARY"
        8 -> "CLOSE"
        9 -> "PING"
        10 -> "PONG"
        else -> "RESERVED_$opcode"
    }

    private fun u8(bytes: ByteArray, offset: Int): Int = bytes[offset].toInt() and 0xff

    private fun u16(bytes: ByteArray, offset: Int): Int =
        (u8(bytes, offset) shl 8) or u8(bytes, offset + 1)

    private fun u64Bounded(bytes: ByteArray, offset: Int): Long {
        var value = 0L
        for (i in 0..7) {
            value = (value shl 8) or u8(bytes, offset + i).toLong()
            if (value < 0L) return Long.MAX_VALUE
        }
        return value
    }
}
