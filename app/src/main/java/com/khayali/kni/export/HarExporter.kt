package com.khayali.kni.export

import com.khayali.kni.db.TrafficEntity
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

/**
 * Exports one captured HTTP transaction as a privacy-first HAR 1.2 entry.
 *
 * Request/response bodies are intentionally omitted. CONNECT entries are
 * explicitly marked as opaque tunnels; their bytes are never presented as HTTP bodies.
 */
object HarExporter {
    private const val REDACTED = "<redacted>"
    private const val INVALID_URL_REDACTED = "<unparseable-url-redacted>"

    private val sensitiveHeaderNames = setOf(
        "authorization",
        "proxy-authorization",
        "cookie",
        "set-cookie",
        "x-api-key",
        "api-key",
        "x-auth-token",
        "x-access-token",
        "authentication",
    )

    private val sensitiveNameFragments = listOf(
        "password",
        "passwd",
        "token",
        "secret",
        "session",
        "credential",
        "api_key",
        "apikey",
        "api-key",
        "access_key",
        "accesskey",
        "private_key",
        "privatekey",
        "signature",
    )

    fun exportSingleEntry(item: TrafficEntity, appVersion: String): String {
        val opaqueTunnel = item.method.equals("CONNECT", ignoreCase = true)
        val requestHeaders = parseHeaders(item.requestHeaders)
        val responseHeaders = parseHeaders(item.responseHeaders)
        val parsedUrl = runCatching { URI(item.url) }.getOrNull()
        val safeUrl = redactUrl(parsedUrl)
        val queryString = buildQueryString(parsedUrl?.rawQuery)

        val request = JSONObject()
            .put("method", item.method)
            .put("url", safeUrl)
            .put("httpVersion", httpVersion(item.requestHeaders, item.protocol))
            .put("cookies", JSONArray())
            .put("headers", requestHeaders)
            .put("queryString", queryString)
            .put("headersSize", headerBytes(item.requestHeaders))
            .put("bodySize", if (opaqueTunnel) 0 else -1)

        val responseStatusLine = item.responseHeaders.lineSequence().firstOrNull().orEmpty()
        val statusText = responseStatusLine.split(Regex("\\s+"), limit = 3).getOrNull(2).orEmpty()
        val responseBodySize = when {
            opaqueTunnel -> -1
            item.responseHeaders.isBlank() -> -1
            else -> (item.bytesDownloaded - headerBytes(item.responseHeaders)).coerceAtLeast(0)
        }
        val content = JSONObject()
            .put("size", responseBodySize)
            .put("mimeType", responseHeadersMimeType(responseHeaders))
            .put("compression", 0)

        val response = JSONObject()
            .put("status", item.statusCode ?: 0)
            .put("statusText", statusText)
            .put("httpVersion", httpVersion(item.responseHeaders, item.protocol))
            .put("cookies", JSONArray())
            .put("headers", responseHeaders)
            .put("content", content)
            .put("redirectURL", "")
            .put("headersSize", headerBytes(item.responseHeaders))
            .put("bodySize", responseBodySize)

        val kni = JSONObject()
            .put("trafficId", item.id)
            .put("hostname", item.hostname)
            .put("connectedIp", item.connectedIp ?: JSONObject.NULL)
            .put("remotePort", item.port)
            .put("resolutionSource", item.resolutionSource ?: JSONObject.NULL)
            .put("opaqueConnectTunnel", opaqueTunnel)
            .put("tlsDecrypted", false)
            .put("tlsVersion", item.tlsVersion ?: JSONObject.NULL)
            .put("tlsSni", item.tlsSni ?: JSONObject.NULL)
            .put("tlsAlpn", item.tlsAlpn ?: JSONObject.NULL)
            .put("tlsCipherSuites", item.tlsCipherSuites ?: JSONObject.NULL)
            .put("tlsHandshakeStatus", item.tlsHandshakeStatus ?: JSONObject.NULL)
            .put("requestPreviewOmitted", true)
            .put("responsePreviewOmitted", true)
            .put("requestPreviewTruncated", item.requestBodyTruncated)
            .put("responsePreviewTruncated", item.responseBodyTruncated)
            .put("bytesUploaded", item.bytesUploaded)
            .put("bytesDownloaded", item.bytesDownloaded)
            .put("error", item.error ?: JSONObject.NULL)
            .put("privacyMode", "REDACTED_HEADERS_AND_QUERY_NO_BODY")

        val entry = JSONObject()
            .put("startedDateTime", Instant.ofEpochMilli(item.createdAt).toString())
            .put("time", item.durationMs.coerceAtLeast(0))
            .put("request", request)
            .put("response", response)
            .put("cache", JSONObject())
            .put(
                "timings",
                JSONObject().put("send", -1).put("wait", -1).put("receive", -1),
            )
            .put("serverIPAddress", item.connectedIp ?: "")
            .put("connection", item.port.toString())
            .put("_kni", kni)

        val log = JSONObject()
            .put("version", "1.2")
            .put("creator", JSONObject().put("name", "Khayali Network Inspector").put("version", appVersion))
            .put("pages", JSONArray())
            .put("entries", JSONArray().put(entry))

        return JSONObject().put("log", log).toString(2)
    }

    private fun parseHeaders(raw: String): JSONArray {
        val result = JSONArray()
        raw.lineSequence().drop(1).forEach { rawLine ->
            val line = rawLine.trimEnd('\r')
            val separator = line.indexOf(':')
            if (separator <= 0) return@forEach
            val name = line.substring(0, separator).trim()
            if (name.isEmpty()) return@forEach
            val originalValue = line.substring(separator + 1).trim()
            val value = if (isSensitiveName(name)) REDACTED else originalValue
            result.put(JSONObject().put("name", name).put("value", value))
        }
        return result
    }

    private fun buildQueryString(rawQuery: String?): JSONArray {
        val result = JSONArray()
        if (rawQuery.isNullOrEmpty()) return result
        rawQuery.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val namePart = pair.substringBefore('=', pair)
            val hasValue = pair.contains('=')
            val valuePart = if (hasValue) pair.substringAfter('=') else ""
            val name = decode(namePart)
            val value = if (isSensitiveName(name)) REDACTED else decode(valuePart)
            result.put(JSONObject().put("name", name).put("value", value))
        }
        return result
    }

    private fun redactUrl(uri: URI?): String {
        if (uri == null) return INVALID_URL_REDACTED
        val scheme = uri.scheme ?: return INVALID_URL_REDACTED
        val authority = uri.rawAuthority?.substringAfterLast('@') ?: return INVALID_URL_REDACTED
        val prefix = "$scheme://$authority" + (uri.rawPath ?: "")
        val query = uri.rawQuery ?: return prefix
        val safeQuery = query.split('&').joinToString("&") { pair ->
            val namePart = pair.substringBefore('=', pair)
            if (!pair.contains('=')) {
                pair
            } else if (isSensitiveName(decode(namePart))) {
                "$namePart=%3Credacted%3E"
            } else {
                pair
            }
        }
        return "$prefix?$safeQuery"
    }

    private fun httpVersion(headers: String, fallback: String): String {
        val firstLine = headers.lineSequence().firstOrNull().orEmpty()
        val match = Regex("HTTP/[0-9.]+").find(firstLine)
        if (match != null) return match.value
        return if (Regex("HTTP/[0-9.]+").matches(fallback)) fallback else "HTTP/1.1"
    }

    private fun responseHeadersMimeType(headers: JSONArray): String {
        for (index in 0 until headers.length()) {
            val header = headers.optJSONObject(index) ?: continue
            if (header.optString("name").equals("content-type", ignoreCase = true)) {
                return header.optString("value").substringBefore(';').trim()
            }
        }
        return ""
    }

    private fun headerBytes(value: String): Int =
        if (value.isBlank()) -1 else value.toByteArray(StandardCharsets.ISO_8859_1).size

    private fun isSensitiveName(name: String): Boolean {
        val normalized = name.trim().lowercase()
        return normalized in sensitiveHeaderNames || sensitiveNameFragments.any { normalized.contains(it) }
    }

    private fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)
}
