package com.khayali.kni.export

import com.khayali.kni.db.TrafficEntity
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HarExporterTest {
    @Test
    fun exportsHar12EntryWithMethodUrlHeadersAndTiming() {
        val root = JSONObject(HarExporter.exportSingleEntry(sample(), "0.4.9"))
        val log = root.getJSONObject("log")
        val entry = log.getJSONArray("entries").getJSONObject(0)
        val request = entry.getJSONObject("request")
        val response = entry.getJSONObject("response")

        assertEquals("1.2", log.getString("version"))
        assertEquals("POST", request.getString("method"))
        assertEquals("https://api.example.test/v1/items?q=one", request.getString("url"))
        assertEquals("HTTP/1.1", request.getString("httpVersion"))
        assertEquals(201, response.getInt("status"))
        assertEquals("application/json", response.getJSONObject("content").getString("mimeType"))
        assertEquals(245L, entry.getLong("time"))
        assertEquals("198.51.100.20", entry.getString("serverIPAddress"))
    }

    @Test
    fun redactsCredentialsCookiesAndSensitiveQueryValues() {
        val root = JSONObject(
            HarExporter.exportSingleEntry(
                sample(
                    url = "https://user:pass@api.example.test/v1/items?token=abc123&name=visible&session_id=xyz&signature=signed-secret&access_key=aws-secret",
                    requestHeaders = "POST /v1/items HTTP/1.1\r\nHost: api.example.test\r\nAuthorization: Bearer top-secret\r\nCookie: sid=private\r\nX-Api-Key: key-value\r\nX-Goog-Api-Key: google-key\r\n",
                ),
                "0.4.9",
            ),
        )
        val request = root.getJSONObject("log").getJSONArray("entries")
            .getJSONObject(0).getJSONObject("request")
        val url = request.getString("url")
        val headers = request.getJSONArray("headers").toString()
        val query = request.getJSONArray("queryString")

        assertFalse(url.contains("abc123"))
        assertFalse(url.contains("xyz"))
        assertFalse(url.contains("signed-secret"))
        assertFalse(url.contains("aws-secret"))
        assertFalse(url.contains("user:pass@"))
        assertTrue(url.contains("%3Credacted%3E"))
        assertFalse(headers.contains("top-secret"))
        assertFalse(headers.contains("private"))
        assertFalse(headers.contains("key-value"))
        assertFalse(headers.contains("google-key"))
        assertEquals("<redacted>", query.getJSONObject(0).getString("value"))
        assertEquals("visible", query.getJSONObject(1).getString("value"))
        assertEquals("<redacted>", query.getJSONObject(2).getString("value"))
        assertEquals("<redacted>", query.getJSONObject(3).getString("value"))
        assertEquals("<redacted>", query.getJSONObject(4).getString("value"))
    }

    @Test
    fun omitsRequestAndResponseBodyPreviewsByDefault() {
        val root = JSONObject(HarExporter.exportSingleEntry(sample(), "0.4.9"))
        val entry = root.getJSONObject("log").getJSONArray("entries").getJSONObject(0)
        val request = entry.getJSONObject("request")
        val response = entry.getJSONObject("response")
        val extension = entry.getJSONObject("_kni")

        assertFalse(request.has("postData"))
        assertFalse(response.getJSONObject("content").has("text"))
        assertTrue(extension.getBoolean("requestPreviewOmitted"))
        assertTrue(extension.getBoolean("responsePreviewOmitted"))
        assertFalse(root.toString().contains("secret-body"))
    }

    @Test
    fun marksConnectAsOpaqueTlsAndDoesNotExportTunnelBytesAsHttpBody() {
        val root = JSONObject(
            HarExporter.exportSingleEntry(
                sample(
                    method = "CONNECT",
                    url = "https://example.test:443",
                    responseHeaders = "HTTP/1.1 200 Connection Established\r\nProxy-Agent: KNI\r\n",
                    statusCode = 200,
                ),
                "0.4.9",
            ),
        )
        val entry = root.getJSONObject("log").getJSONArray("entries").getJSONObject(0)
        val extension = entry.getJSONObject("_kni")

        assertTrue(extension.getBoolean("opaqueConnectTunnel"))
        assertFalse(extension.getBoolean("tlsDecrypted"))
        assertEquals(-1, entry.getJSONObject("response").getJSONObject("content").getInt("size"))
        assertFalse(entry.getJSONObject("response").getJSONObject("content").has("text"))
    }

    @Test
    fun escapesUnicodeAndJsonControlCharactersInHeaderValues() {
        val root = JSONObject(
            HarExporter.exportSingleEntry(
                sample(requestHeaders = "GET / HTTP/1.1\r\nX-Note: مرحبا \"KNI\"\r\n"),
                "0.4.9",
            ),
        )
        val headers = root.getJSONObject("log").getJSONArray("entries")
            .getJSONObject(0).getJSONObject("request").getJSONArray("headers")
        assertEquals("مرحبا \"KNI\"", headers.getJSONObject(0).getString("value"))
    }

    private fun sample(
        method: String = "POST",
        url: String = "https://api.example.test/v1/items?q=one",
        requestHeaders: String = "POST /v1/items HTTP/1.1\r\nHost: api.example.test\r\nContent-Type: application/json\r\nX-Trace: abc\r\n",
        responseHeaders: String = "HTTP/1.1 201 Created\r\nContent-Type: application/json; charset=utf-8\r\nServer: test\r\n",
        statusCode: Int = 201,
    ) = TrafficEntity(
        id = 7L,
        createdAt = 1_765_000_000_000L,
        method = method,
        url = url,
        hostname = "api.example.test",
        port = 443,
        connectedIp = "198.51.100.20",
        resolutionSource = "SYSTEM_DNS",
        protocol = "HTTP/1.1",
        statusCode = statusCode,
        requestHeaders = requestHeaders,
        responseHeaders = responseHeaders,
        requestBodyPreview = "secret-body".toByteArray(),
        responseBodyPreview = "{\"ok\":true}".toByteArray(),
        requestBodyTruncated = false,
        responseBodyTruncated = false,
        bytesUploaded = 180,
        bytesDownloaded = 95,
        durationMs = 245,
        tlsVersion = "TLSv1.3",
        tlsSni = "api.example.test",
        tlsAlpn = "h2",
        tlsCipherSuites = "4865",
        tlsHandshakeStatus = "COMPLETED",
    )
}
