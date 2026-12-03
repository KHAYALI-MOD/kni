package com.khayali.kni.proxy

import com.khayali.kni.db.HostOverrideDao
import com.khayali.kni.db.HostOverrideEntity
import com.khayali.kni.db.TrafficDao
import com.khayali.kni.db.TrafficEntity
import com.khayali.kni.net.DefaultOutboundConnectionManager
import com.khayali.kni.net.HostOverrideEngine
import com.khayali.kni.net.HostnameNormalizer
import com.khayali.kni.net.ResolutionPipeline
import java.io.BufferedInputStream
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.InputStreamReader
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyHostOverrideIntegrationTest {
    private var proxy: ProxyServer? = null

    @After
    fun tearDown() {
        proxy?.stop()
        proxy = null
    }

    @Test
    fun httpRequestConnectsToMappedIpAndPreservesHostHeader() {
        val upstream = ServerSocket(0)
        val upstreamPort = upstream.localPort
        val receivedHost = AtomicReference<String?>(null)
        val upstreamDone = CountDownLatch(1)
        val upstreamThread = Thread {
            try {
                upstream.accept().use { socket ->
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1))
                    var line: String?
                    while (true) {
                        line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Host:", ignoreCase = true)) receivedHost.set(line)
                    }
                    socket.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 4\r\nConnection: close\r\n\r\npong"
                            .toByteArray(StandardCharsets.ISO_8859_1),
                    )
                    socket.getOutputStream().flush()
                }
            } finally {
                upstreamDone.countDown()
                upstream.close()
            }
        }.apply { isDaemon = true; start() }

        val hostDao = FakeHostOverrideDao()
        HostOverrideEngine(hostDao).put("kni-test.invalid", "127.0.0.1", upstreamPort)
        val trafficDao = FakeTrafficDao()
        val proxyPort = freePort()
        proxy = ProxyServer(
            outbound = DefaultOutboundConnectionManager(ResolutionPipeline(HostOverrideEngine(hostDao))),
            trafficDao = trafficDao,
            listenPort = proxyPort,
        ).also { it.start() }

        Socket("127.0.0.1", proxyPort).use { client ->
            client.soTimeout = 5_000
            client.getOutputStream().write(
                ("GET http://kni-test.invalid:$upstreamPort/path HTTP/1.1\r\n" +
                    "Host: kni-test.invalid:$upstreamPort\r\nConnection: close\r\n\r\n")
                    .toByteArray(StandardCharsets.ISO_8859_1),
            )
            client.getOutputStream().flush()
            val response = client.getInputStream().readBytes().toString(StandardCharsets.ISO_8859_1)
            assertTrue(response.contains("200 OK"))
            assertTrue(response.endsWith("pong"))
        }

        assertTrue("Upstream did not finish", upstreamDone.await(5, TimeUnit.SECONDS))
        upstreamThread.join(1_000)
        assertEquals("Host: kni-test.invalid:$upstreamPort", receivedHost.get())
        assertTrue("Traffic row was not stored", trafficDao.insertedLatch.await(5, TimeUnit.SECONDS))
        assertTrue(
            "Traffic record must show the mapped numeric IP and source",
            trafficDao.inserted.any {
                it.connectedIp == "127.0.0.1" && it.resolutionSource == "MANUAL_EXACT"
            },
        )
    }


    @Test
    fun connectTunnelExtractsAndStoresTlsClientHelloMetadata() {
        val clientHello = buildTestClientHello()
        val upstream = ServerSocket(0)
        val upstreamPort = upstream.localPort
        val upstreamDone = CountDownLatch(1)
        val upstreamThread = Thread {
            try {
                upstream.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val received = ByteArray(clientHello.size)
                    var offset = 0
                    while (offset < received.size) {
                        val count = socket.getInputStream().read(received, offset, received.size - offset)
                        if (count < 0) break
                        offset += count
                    }
                    assertEquals(clientHello.size, offset)
                    assertTrue(received.contentEquals(clientHello))
                    socket.shutdownOutput()
                }
            } finally {
                upstreamDone.countDown()
                upstream.close()
            }
        }.apply { isDaemon = true; start() }

        val hostDao = FakeHostOverrideDao()
        HostOverrideEngine(hostDao).put("tls-meta-kni.invalid", "127.0.0.1", upstreamPort)
        val trafficDao = FakeTrafficDao()
        val proxyPort = freePort()
        proxy = ProxyServer(
            outbound = DefaultOutboundConnectionManager(ResolutionPipeline(HostOverrideEngine(hostDao))),
            trafficDao = trafficDao,
            listenPort = proxyPort,
        ).also { it.start() }

        Socket("127.0.0.1", proxyPort).use { client ->
            client.soTimeout = 5_000
            client.getOutputStream().write(
                ("CONNECT tls-meta-kni.invalid:$upstreamPort HTTP/1.1\r\n" +
                    "Host: tls-meta-kni.invalid:$upstreamPort\r\n\r\n")
                    .toByteArray(StandardCharsets.ISO_8859_1),
            )
            client.getOutputStream().flush()
            val input = client.getInputStream()
            assertTrue(readAsciiLine(input).contains("200 Connection Established"))
            while (readAsciiLine(input).isNotEmpty()) { }
            client.getOutputStream().write(clientHello)
            client.getOutputStream().flush()
            client.shutdownOutput()
            input.readBytes()
        }

        assertTrue("TLS metadata upstream did not finish", upstreamDone.await(5, TimeUnit.SECONDS))
        assertTrue("TLS CONNECT traffic row was not stored", trafficDao.insertedLatch.await(5, TimeUnit.SECONDS))
        val record = trafficDao.inserted.firstOrNull {
            it.method == "CONNECT" && it.hostname == "tls-meta-kni.invalid"
        }
        assertTrue("TLS CONNECT record is missing", record != null)
        assertEquals("127.0.0.1", record!!.connectedIp)
        assertEquals("MANUAL_EXACT", record.resolutionSource)
        assertEquals("api.example.test", record.tlsSni)
        assertEquals("h2, http/1.1", record.tlsAlpn)
        assertEquals("TLS 1.3, TLS 1.2", record.tlsVersion)
        assertEquals("CLIENT_HELLO_PARSED", record.tlsHandshakeStatus)
        upstreamThread.join(1_000)
    }

    @Test
    fun websocketUpgradeFramesAreParsedAndStoredInTrafficRecord() {
        val upstream = ServerSocket(0)
        val upstreamPort = upstream.localPort
        val upstreamDone = CountDownLatch(1)
        val clientFrame = maskedWebSocketTextFrame("hello")
        val serverFrame = byteArrayOf(0x81.toByte(), 0x05, 'w'.code.toByte(), 'o'.code.toByte(), 'r'.code.toByte(), 'l'.code.toByte(), 'd'.code.toByte())
        val upstreamThread = Thread {
            try {
                upstream.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream(), StandardCharsets.ISO_8859_1))
                    val headers = StringBuilder()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        headers.append(line).append("\r\n")
                    }
                    assertTrue(headers.toString().contains("Upgrade: websocket", ignoreCase = true))
                    socket.getOutputStream().write(
                        "HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n\r\n"
                            .toByteArray(StandardCharsets.ISO_8859_1),
                    )
                    socket.getOutputStream().flush()
                    val received = ByteArray(clientFrame.size)
                    var offset = 0
                    while (offset < received.size) {
                        val count = socket.getInputStream().read(received, offset, received.size - offset)
                        if (count < 0) break
                        offset += count
                    }
                    assertEquals(clientFrame.size, offset)
                    assertTrue(received.contentEquals(clientFrame))
                    socket.getOutputStream().write(serverFrame)
                    socket.getOutputStream().flush()
                    socket.shutdownOutput()
                }
            } finally {
                upstreamDone.countDown()
                upstream.close()
            }
        }.apply { isDaemon = true; start() }

        val hostDao = FakeHostOverrideDao()
        HostOverrideEngine(hostDao).put("ws-kni-test.invalid", "127.0.0.1", upstreamPort)
        val trafficDao = FakeTrafficDao()
        val proxyPort = freePort()
        proxy = ProxyServer(
            outbound = DefaultOutboundConnectionManager(ResolutionPipeline(HostOverrideEngine(hostDao))),
            trafficDao = trafficDao,
            listenPort = proxyPort,
        ).also { it.start() }

        Socket("127.0.0.1", proxyPort).use { client ->
            client.soTimeout = 5_000
            client.getOutputStream().write(
                ("GET http://ws-kni-test.invalid:$upstreamPort/chat HTTP/1.1\r\n" +
                    "Host: ws-kni-test.invalid:$upstreamPort\r\n" +
                    "Upgrade: websocket\r\n" +
                    "Connection: Upgrade\r\n" +
                    "Sec-WebSocket-Version: 13\r\n" +
                    "Sec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n")
                    .toByteArray(StandardCharsets.ISO_8859_1),
            )
            client.getOutputStream().flush()
            val input = client.getInputStream()
            assertTrue(readAsciiLine(input).contains("101 Switching Protocols"))
            while (readAsciiLine(input).isNotEmpty()) { }
            client.getOutputStream().write(clientFrame)
            client.getOutputStream().flush()
            client.shutdownOutput()
            val responseFrame = ByteArray(serverFrame.size)
            var offset = 0
            while (offset < responseFrame.size) {
                val count = input.read(responseFrame, offset, responseFrame.size - offset)
                if (count < 0) break
                offset += count
            }
            assertEquals(serverFrame.size, offset)
            assertTrue(responseFrame.contentEquals(serverFrame))
        }

        assertTrue("WebSocket upstream did not finish", upstreamDone.await(5, TimeUnit.SECONDS))
        assertTrue("WebSocket traffic row was not stored", trafficDao.insertedLatch.await(5, TimeUnit.SECONDS))
        val record = trafficDao.inserted.firstOrNull {
            it.method == "GET" && it.protocol == "WebSocket" && it.hostname == "ws-kni-test.invalid"
        }
        assertTrue("WebSocket traffic record is missing", record != null)
        val json = record!!.webSocketDataJson.orEmpty()
        assertTrue(json.contains("\"status\":\"PARSED\""))
        assertTrue(json.contains("\"direction\":\"CLIENT_TO_SERVER\""))
        assertTrue(json.contains("\"direction\":\"SERVER_TO_CLIENT\""))
        assertTrue(json.contains("\"text\":\"hello\""))
        assertTrue(json.contains("\"text\":\"world\""))
        upstreamThread.join(1_000)
    }

    @Test
    fun connectTunnelUsesMappedIpAndRelaysOpaqueBytes() {
        val upstream = ServerSocket(0)
        val upstreamPort = upstream.localPort
        val upstreamDone = CountDownLatch(1)
        val upstreamThread = Thread {
            try {
                upstream.accept().use { socket ->
                    val incoming = ByteArray(5)
                    var offset = 0
                    while (offset < incoming.size) {
                        val count = socket.getInputStream().read(incoming, offset, incoming.size - offset)
                        if (count < 0) break
                        offset += count
                    }
                    assertEquals("hello", String(incoming, 0, offset, StandardCharsets.ISO_8859_1))
                    socket.getOutputStream().write("world".toByteArray(StandardCharsets.ISO_8859_1))
                    socket.getOutputStream().flush()
                    socket.shutdownOutput()
                }
            } finally {
                upstreamDone.countDown()
                upstream.close()
            }
        }.apply { isDaemon = true; start() }

        val hostDao = FakeHostOverrideDao()
        HostOverrideEngine(hostDao).put("tls-kni-test.invalid", "127.0.0.1", upstreamPort)
        val trafficDao = FakeTrafficDao()
        val proxyPort = freePort()
        proxy = ProxyServer(
            outbound = DefaultOutboundConnectionManager(ResolutionPipeline(HostOverrideEngine(hostDao))),
            trafficDao = trafficDao,
            listenPort = proxyPort,
        ).also { it.start() }

        Socket("127.0.0.1", proxyPort).use { client ->
            client.soTimeout = 5_000
            client.getOutputStream().write(
                ("CONNECT tls-kni-test.invalid:$upstreamPort HTTP/1.1\r\n" +
                    "Host: tls-kni-test.invalid:$upstreamPort\r\n\r\n")
                    .toByteArray(StandardCharsets.ISO_8859_1),
            )
            client.getOutputStream().flush()
            val input = client.getInputStream()
            val statusLine = readAsciiLine(input)
            assertTrue(statusLine.contains("200 Connection Established"))
            while (readAsciiLine(input).isNotEmpty()) { }

            client.getOutputStream().write("hello".toByteArray(StandardCharsets.ISO_8859_1))
            client.getOutputStream().flush()
            val reply = input.readNBytes(5)
            assertEquals("world", String(reply, StandardCharsets.ISO_8859_1))
        }

        assertTrue("CONNECT upstream did not finish", upstreamDone.await(5, TimeUnit.SECONDS))
        assertTrue("CONNECT traffic row was not stored", trafficDao.insertedLatch.await(5, TimeUnit.SECONDS))
        val connectRecord = trafficDao.inserted.firstOrNull {
            it.method == "CONNECT" && it.hostname == "tls-kni-test.invalid"
        }
        assertTrue(
            "CONNECT record must show the mapped IP and original Hostname",
            connectRecord != null &&
                connectRecord.connectedIp == "127.0.0.1" &&
                connectRecord.resolutionSource == "MANUAL_EXACT",
        )
        assertEquals("hello", String(connectRecord!!.requestBodyPreview!!, StandardCharsets.ISO_8859_1))
        assertEquals("world", String(connectRecord.responseBodyPreview!!, StandardCharsets.ISO_8859_1))
        assertFalse(connectRecord.requestBodyTruncated)
        assertFalse(connectRecord.responseBodyTruncated)
        upstreamThread.join(1_000)
    }


    @Test
    fun expectContinueWaitsForUpstream100BeforeSendingRequestBody() {
        val upstream = ServerSocket(0)
        val upstreamPort = upstream.localPort
        val receivedExpect = AtomicReference<String?>(null)
        val receivedBody = AtomicReference<String?>(null)
        val upstreamError = AtomicReference<Throwable?>(null)
        val upstreamDone = CountDownLatch(1)
        val upstreamThread = Thread {
            try {
                upstream.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val input = BufferedInputStream(socket.getInputStream())
                    while (true) {
                        val line = readAsciiLine(input)
                        if (line.isEmpty()) break
                        if (line.startsWith("Expect:", ignoreCase = true)) receivedExpect.set(line)
                    }
                    socket.getOutputStream().write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(StandardCharsets.ISO_8859_1))
                    socket.getOutputStream().flush()
                    val body = ByteArray(4)
                    var offset = 0
                    while (offset < body.size) {
                        val count = input.read(body, offset, body.size - offset)
                        if (count < 0) break
                        offset += count
                    }
                    receivedBody.set(String(body, 0, offset, StandardCharsets.ISO_8859_1))
                    socket.getOutputStream().write(
                        "HTTP/1.1 200 OK\r\nContent-Length: 2\r\nConnection: close\r\n\r\nok"
                            .toByteArray(StandardCharsets.ISO_8859_1),
                    )
                    socket.getOutputStream().flush()
                }
            } catch (error: Throwable) {
                upstreamError.set(error)
            } finally {
                upstreamDone.countDown()
                upstream.close()
            }
        }.apply { isDaemon = true; start() }

        val hostDao = FakeHostOverrideDao()
        HostOverrideEngine(hostDao).put("expect-kni-test.invalid", "127.0.0.1", upstreamPort)
        val trafficDao = FakeTrafficDao()
        val proxyPort = freePort()
        proxy = ProxyServer(
            outbound = DefaultOutboundConnectionManager(ResolutionPipeline(HostOverrideEngine(hostDao))),
            trafficDao = trafficDao,
            listenPort = proxyPort,
        ).also { it.start() }

        Socket("127.0.0.1", proxyPort).use { client ->
            client.soTimeout = 5_000
            val input = client.getInputStream()
            client.getOutputStream().write(
                ("POST http://expect-kni-test.invalid:$upstreamPort/upload HTTP/1.1\r\n" +
                    "Host: expect-kni-test.invalid:$upstreamPort\r\n" +
                    "Expect: 100-continue\r\nContent-Length: 4\r\nConnection: close\r\n\r\n")
                    .toByteArray(StandardCharsets.ISO_8859_1),
            )
            client.getOutputStream().flush()
            assertEquals("HTTP/1.1 100 Continue", readAsciiLine(input))
            while (readAsciiLine(input).isNotEmpty()) { }
            client.getOutputStream().write("DATA".toByteArray(StandardCharsets.ISO_8859_1))
            client.getOutputStream().flush()
            assertEquals("HTTP/1.1 200 OK", readAsciiLine(input))
            while (readAsciiLine(input).isNotEmpty()) { }
            assertEquals("ok", input.readBytes().toString(StandardCharsets.ISO_8859_1))
        }
        assertTrue("Upstream did not finish", upstreamDone.await(5, TimeUnit.SECONDS))
        upstreamThread.join(1_000)
        upstreamError.get()?.let { throw AssertionError("Upstream Expect test failed", it) }
        assertEquals("Expect: 100-continue", receivedExpect.get())
        assertEquals("DATA", receivedBody.get())
        assertTrue("Traffic row was not stored", trafficDao.insertedLatch.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun expectContinueForwardsEarly417WithoutSendingRequestBody() {
        val upstream = ServerSocket(0)
        val upstreamPort = upstream.localPort
        val receivedExpect = AtomicReference<String?>(null)
        val firstByteAfterEarlyResponse = AtomicReference<Int?>(null)
        val upstreamError = AtomicReference<Throwable?>(null)
        val upstreamDone = CountDownLatch(1)
        val upstreamThread = Thread {
            try {
                upstream.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val input = BufferedInputStream(socket.getInputStream())
                    while (true) {
                        val line = readAsciiLine(input)
                        if (line.isEmpty()) break
                        if (line.startsWith("Expect:", ignoreCase = true)) receivedExpect.set(line)
                    }
                    socket.getOutputStream().write(
                        "HTTP/1.1 417 Expectation Failed\r\nContent-Length: 4\r\nConnection: close\r\n\r\nNOPE"
                            .toByteArray(StandardCharsets.ISO_8859_1),
                    )
                    socket.getOutputStream().flush()
                    firstByteAfterEarlyResponse.set(input.read())
                }
            } catch (error: Throwable) {
                upstreamError.set(error)
            } finally {
                upstreamDone.countDown()
                upstream.close()
            }
        }.apply { isDaemon = true; start() }

        val hostDao = FakeHostOverrideDao()
        HostOverrideEngine(hostDao).put("expect-early-kni-test.invalid", "127.0.0.1", upstreamPort)
        val trafficDao = FakeTrafficDao()
        val proxyPort = freePort()
        proxy = ProxyServer(
            outbound = DefaultOutboundConnectionManager(ResolutionPipeline(HostOverrideEngine(hostDao))),
            trafficDao = trafficDao,
            listenPort = proxyPort,
        ).also { it.start() }

        Socket("127.0.0.1", proxyPort).use { client ->
            client.soTimeout = 5_000
            val input = client.getInputStream()
            client.getOutputStream().write(
                ("POST http://expect-early-kni-test.invalid:$upstreamPort/upload HTTP/1.1\r\n" +
                    "Host: expect-early-kni-test.invalid:$upstreamPort\r\n" +
                    "Expect: 100-continue\r\nContent-Length: 4\r\nConnection: close\r\n\r\n")
                    .toByteArray(StandardCharsets.ISO_8859_1),
            )
            client.getOutputStream().flush()
            assertEquals("HTTP/1.1 417 Expectation Failed", readAsciiLine(input))
            while (readAsciiLine(input).isNotEmpty()) { }
            assertEquals("NOPE", input.readBytes().toString(StandardCharsets.ISO_8859_1))
        }
        assertTrue("Upstream did not finish", upstreamDone.await(5, TimeUnit.SECONDS))
        upstreamThread.join(1_000)
        upstreamError.get()?.let { throw AssertionError("Upstream early response test failed", it) }
        assertEquals("Expect: 100-continue", receivedExpect.get())
        assertEquals(-1, firstByteAfterEarlyResponse.get())
        assertTrue("Traffic row was not stored", trafficDao.insertedLatch.await(5, TimeUnit.SECONDS))
    }

    private fun maskedWebSocketTextFrame(value: String): ByteArray {
        val payload = value.toByteArray(StandardCharsets.UTF_8)
        val mask = byteArrayOf(0x01, 0x23, 0x45, 0x67)
        val out = ByteArrayOutputStream()
        out.write(0x81)
        out.write(0x80 or payload.size)
        out.write(mask)
        payload.forEachIndexed { index, byte ->
            out.write(byte.toInt() xor (mask[index and 3].toInt() and 0xff))
        }
        return out.toByteArray()
    }

    private fun buildTestClientHello(): ByteArray {
        fun u16(value: Int) = byteArrayOf((value ushr 8).toByte(), value.toByte())
        fun u24(value: Int) = byteArrayOf((value ushr 16).toByte(), (value ushr 8).toByte(), value.toByte())
        fun extension(type: Int, data: ByteArray) = u16(type) + u16(data.size) + data

        val host = "api.example.test".toByteArray(StandardCharsets.US_ASCII)
        val sniEntry = byteArrayOf(0) + u16(host.size) + host
        val sniData = u16(sniEntry.size) + sniEntry
        val alpnList = byteArrayOf(2) + "h2".toByteArray() +
            byteArrayOf(8) + "http/1.1".toByteArray()
        val alpnData = u16(alpnList.size) + alpnList
        val supportedVersions = byteArrayOf(4, 3, 4, 3, 3)
        val extensions = extension(0, sniData) +
            extension(16, alpnData) +
            extension(43, supportedVersions)
        val body = byteArrayOf(3, 3) + ByteArray(32) +
            byteArrayOf(0) +
            byteArrayOf(0, 4, 0x13, 0x01, 0x13, 0x02) +
            byteArrayOf(1, 0) +
            u16(extensions.size) + extensions
        val handshake = byteArrayOf(1) + u24(body.size) + body
        return byteArrayOf(22, 3, 1) + u16(handshake.size) + handshake
    }

    private fun readAsciiLine(input: java.io.InputStream): String {
        val output = java.io.ByteArrayOutputStream()
        while (true) {
            val value = input.read()
            if (value < 0) break
            if (value == '\n'.code) break
            output.write(value)
        }
        val bytes = output.toByteArray()
        val length = if (bytes.isNotEmpty() && bytes.last() == '\r'.code.toByte()) bytes.size - 1 else bytes.size
        return String(bytes, 0, length, StandardCharsets.ISO_8859_1)
    }

    private fun freePort(): Int = ServerSocket(0).use { it.localPort }

    private class FakeHostOverrideDao : HostOverrideDao {
        private val rows = CopyOnWriteArrayList<HostOverrideEntity>()

        override fun upsert(entity: HostOverrideEntity): Long {
            val old = rows.firstOrNull { it.ruleKey == entity.ruleKey }
            val id = entity.id.takeIf { it > 0L } ?: old?.id ?: ((rows.maxOfOrNull { it.id } ?: 0L) + 1L)
            rows.removeIf { it.ruleKey == entity.ruleKey }
            rows += entity.copy(id = id)
            return id
        }

        override fun findByRuleKey(ruleKey: String): HostOverrideEntity? =
            rows.firstOrNull { it.ruleKey == ruleKey }

        override fun findById(id: Long): HostOverrideEntity? =
            rows.firstOrNull { it.id == id }

        override fun findEnabledExact(hostname: String, port: Int, now: Long): HostOverrideEntity? = rows
            .filter {
                it.enabled && it.hostname == hostname &&
                    (it.port == null || it.port == port) &&
                    (it.expiresAt?.let { expiry -> expiry > now } ?: true)
            }
            .sortedBy { if (it.port == port) 0 else 1 }
            .firstOrNull()

        override fun findEnabledWildcard(hostname: String, port: Int, now: Long): HostOverrideEntity? = rows
            .filter {
                it.enabled && it.hostname.startsWith("*.") &&
                    HostnameNormalizer.wildcardMatches(hostname, it.hostname) &&
                    (it.port == null || it.port == port) &&
                    (it.expiresAt?.let { expiry -> expiry > now } ?: true)
            }
            .sortedWith(
                compareByDescending<HostOverrideEntity> { it.hostname.length }
                    .thenBy { if (it.port == port) 0 else 1 },
            )
            .firstOrNull()

        override fun getAll(): List<HostOverrideEntity> = rows.toList()

        override fun setEnabled(id: Long, enabled: Boolean, now: Long): Int {
            val index = rows.indexOfFirst { it.id == id }
            if (index < 0) return 0
            rows[index] = rows[index].copy(enabled = enabled, updatedAt = now)
            return 1
        }

        override fun setFavorite(id: Long, favorite: Boolean, now: Long): Int {
            val index = rows.indexOfFirst { it.id == id }
            if (index < 0) return 0
            rows[index] = rows[index].copy(favorite = favorite, updatedAt = now)
            return 1
        }

        override fun deleteById(id: Long) {
            rows.removeIf { it.id == id }
        }
    }

    private class FakeTrafficDao : TrafficDao {
        val inserted = CopyOnWriteArrayList<TrafficEntity>()
        val insertedLatch = CountDownLatch(1)

        override fun insert(entity: TrafficEntity): Long {
            val id = entity.id.takeIf { it > 0L } ?: (inserted.size + 1L)
            inserted += entity.copy(id = id)
            insertedLatch.countDown()
            return id
        }

        override fun latest(limit: Int): List<TrafficEntity> = inserted.take(limit)

        override fun byId(id: Long): TrafficEntity? = inserted.firstOrNull { it.id == id }

        override fun favorites(limit: Int): List<TrafficEntity> =
            inserted.filter { it.favorite }.take(limit)

        override fun search(query: String, favoritesOnly: Boolean, limit: Int): List<TrafficEntity> =
            inserted.filter { item ->
                (!favoritesOnly || item.favorite) &&
                    (query.isBlank() || listOf(
                        item.hostname, item.url, item.connectedIp.orEmpty(), item.method, item.protocol,
                    ).any { it.contains(query, ignoreCase = true) })
            }.take(limit)

        override fun setFavorite(id: Long, favorite: Boolean) {
            val index = inserted.indexOfFirst { it.id == id }
            if (index >= 0) inserted[index] = inserted[index].copy(favorite = favorite)
        }

        override fun setRemark(id: Long, remark: String?) {
            val index = inserted.indexOfFirst { it.id == id }
            if (index >= 0) inserted[index] = inserted[index].copy(remark = remark)
        }

        override fun deleteById(id: Long) {
            inserted.removeIf { it.id == id }
        }

        override fun trimTo(maxRows: Int) {
            val recentNonFavorites = inserted.filterNot { it.favorite }
                .takeLast(maxRows.coerceAtLeast(0))
                .toSet()
            inserted.removeIf { !it.favorite && it !in recentNonFavorites }
        }
    }
}
