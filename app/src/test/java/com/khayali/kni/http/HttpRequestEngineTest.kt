package com.khayali.kni.http

import com.khayali.kni.db.TrafficDao
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.net.OpenedConnection
import com.khayali.kni.net.ResolutionSource
import com.khayali.kni.net.ResolvedTarget
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.EOFException
import java.io.IOException
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpRequestEngineTest {
    @Test
    fun sendsHttpRequestThroughResolvedIpAndStoresRealResponse() {
        val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val received = AtomicReference<ReceivedRequest?>()
        val serverFailure = AtomicReference<Throwable?>()
        val serverThread = Thread {
            try {
                server.accept().use { socket ->
                    val input = BufferedInputStream(socket.getInputStream())
                    val requestLine = readCrlfLine(input)
                    val headers = linkedMapOf<String, String>()
                    while (true) {
                        val line = readCrlfLine(input)
                        if (line.isEmpty()) break
                        val colon = line.indexOf(':')
                        if (colon > 0) {
                            headers[line.substring(0, colon).trim().lowercase()] =
                                line.substring(colon + 1).trim()
                        }
                    }
                    val length = headers["content-length"]?.toIntOrNull() ?: 0
                    val body = ByteArray(length)
                    var offset = 0
                    while (offset < length) {
                        val count = input.read(body, offset, length - offset)
                        if (count < 0) throw EOFException("Request body ended early")
                        offset += count
                    }
                    received.set(ReceivedRequest(requestLine, headers, String(body, StandardCharsets.UTF_8)))
                    val response = "HTTP/1.1 201 Created\r\nContent-Type: text/plain\r\nContent-Length: 4\r\nConnection: close\r\n\r\npong"
                    BufferedOutputStream(socket.getOutputStream()).use { output ->
                        output.write(response.toByteArray(StandardCharsets.ISO_8859_1))
                        output.flush()
                    }
                }
            } catch (error: Throwable) {
                serverFailure.set(error)
            }
        }.apply { isDaemon = true; start() }

        val dao = RecordingTrafficDao()
        val target = ResolvedTarget(
            originalHostname = "api.example.test",
            port = server.localPort,
            resolvedIp = "127.0.0.1",
            allIps = listOf("127.0.0.1"),
            source = ResolutionSource.MANUAL_EXACT,
            winningRuleId = 77L,
            resolutionReason = "test Host Override",
        )
        val engine = HttpRequestEngine(
            resolver = { hostname, port ->
                assertEquals("api.example.test", hostname)
                assertEquals(server.localPort, port)
                target
            },
            connector = { resolved ->
                assertEquals(target, resolved)
                OpenedConnection(
                    target = target,
                    connectedIp = "127.0.0.1",
                    socket = Socket("127.0.0.1", server.localPort),
                )
            },
            trafficDao = dao.dao,
        )

        val result = engine.execute(
            HttpRequestDraft(
                method = "POST",
                url = "http://api.example.test:${server.localPort}/submit?q=1",
                headers = "Content-Type: text/plain\nX-Trace: test",
                body = "hello",
            ),
        )

        serverThread.join(5_000)
        server.close()
        assertFalse("Loopback server did not finish", serverThread.isAlive)
        serverFailure.get()?.let { throw AssertionError("Loopback server failed", it) }

        assertTrue(result.success)
        assertEquals(201, result.statusCode)
        assertEquals("127.0.0.1", result.connectedIp)
        assertEquals("MANUAL_EXACT", result.resolutionSource)
        assertTrue(result.bytesUploaded > 5)
        assertTrue(result.bytesDownloaded >= 4)

        val request = received.get()
        assertNotNull(request)
        assertEquals("POST /submit?q=1 HTTP/1.1", request!!.startLine)
        assertEquals("api.example.test:${server.localPort}", request.headers["host"])
        assertEquals("text/plain", request.headers["content-type"])
        assertEquals("test", request.headers["x-trace"])
        assertEquals("5", request.headers["content-length"])
        assertEquals("hello", request.body)

        val stored = dao.entity
        assertNotNull(stored)
        assertEquals("api.example.test", stored!!.hostname)
        assertEquals("127.0.0.1", stored.connectedIp)
        assertEquals("MANUAL_EXACT", stored.resolutionSource)
        assertEquals(201, stored.statusCode)
        assertEquals("hello", String(stored.requestBodyPreview!!, StandardCharsets.UTF_8))
        assertEquals("pong", String(stored.responseBodyPreview!!, StandardCharsets.UTF_8))
        assertNull(stored.error)
    }

    @Test
    fun storesResolutionAndConnectionFailuresInTrafficHistory() {
        val dao = RecordingTrafficDao()
        val target = ResolvedTarget(
            originalHostname = "offline.example.test",
            port = 8080,
            resolvedIp = "192.0.2.10",
            allIps = listOf("192.0.2.10"),
            source = ResolutionSource.MANUAL_WILDCARD,
            resolutionReason = "test wildcard",
        )
        val engine = HttpRequestEngine(
            resolver = { _, _ -> target },
            connector = { throw IOException("simulated upstream failure") },
            trafficDao = dao.dao,
        )

        val result = engine.execute(
            HttpRequestDraft(method = "GET", url = "http://offline.example.test:8080/check"),
        )

        assertFalse(result.success)
        assertEquals("simulated upstream failure", result.error)
        val stored = dao.entity
        assertNotNull(stored)
        assertEquals("MANUAL_WILDCARD", stored!!.resolutionSource)
        assertEquals("simulated upstream failure", stored.error)
        assertNull(stored.connectedIp)
    }

    @Test
    fun rejectsManagedHeadersThatCouldOverrideHostOrMessageFraming() {
        val dao = RecordingTrafficDao()
        val engine = HttpRequestEngine(
            resolver = { _, _ -> throw AssertionError("Resolver must not run for an invalid draft") },
            connector = { throw AssertionError("Connector must not run for an invalid draft") },
            trafficDao = dao.dao,
        )

        val result = runCatching {
            engine.execute(
                HttpRequestDraft(
                    method = "GET",
                    url = "http://example.test/",
                    headers = "Host: attacker.test",
                ),
            )
        }.exceptionOrNull()

        assertTrue(result is IllegalArgumentException)
        assertNull(dao.entity)
    }

    private fun readCrlfLine(input: BufferedInputStream): String {
        val output = java.io.ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) throw EOFException("Unexpected EOF in HTTP request headers")
            if (value == '\r'.code) {
                if (input.read() != '\n'.code) throw IOException("Malformed CRLF")
                return output.toString("ISO-8859-1")
            }
            if (value == '\n'.code) throw IOException("Bare LF is not accepted")
            output.write(value)
            if (output.size() > 32 * 1024) throw IOException("Test request header too large")
        }
    }

    private data class ReceivedRequest(
        val startLine: String,
        val headers: Map<String, String>,
        val body: String,
    )

    private class RecordingTrafficDao : InvocationHandler {
        @Volatile var entity: TrafficEntity? = null
            private set

        val dao: TrafficDao = Proxy.newProxyInstance(
            TrafficDao::class.java.classLoader,
            arrayOf(TrafficDao::class.java),
            this,
        ) as TrafficDao

        override fun invoke(proxy: Any?, method: Method, args: Array<out Any?>?): Any? =
            when (method.name) {
                "insert" -> {
                    entity = args?.get(0) as TrafficEntity
                    41L
                }
                "trimTo" -> null
                else -> throw UnsupportedOperationException("Unexpected TrafficDao call: ${method.name}")
            }
    }
}
