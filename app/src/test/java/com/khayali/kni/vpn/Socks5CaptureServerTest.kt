package com.khayali.kni.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class Socks5CaptureServerTest {
    @Test
    fun bindsConfiguredLoopbackPort() {
        val requestedPort = ServerSocket(0).use { it.localPort }
        val socks = Socks5CaptureServer(
            tcpConnector = { _, _ -> throw AssertionError("TCP connector must not be called") },
            udpResolver = { host, port -> Socks5UdpTarget(host, port, "127.0.0.1", "TEST") },
            datagramProtector = Socks5DatagramProtector { _: DatagramSocket -> true },
            trafficSink = Socks5TrafficSink { },
            listenPort = requestedPort,
        )
        try {
            socks.start()
            assertEquals(requestedPort, socks.port)
            assertTrue(socks.isRunning())
        } finally {
            socks.close()
        }
    }

    @Test
    fun connectsAndRecordsBidirectionalTcpStream() {
        val echoServer = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
        val echoPayload = "kni-phase4-tcp".toByteArray()
        val echoThread = thread(isDaemon = true, name = "test-echo") {
            echoServer.accept().use { upstream ->
                val buffer = ByteArray(echoPayload.size)
                DataInputStream(upstream.getInputStream()).readFully(buffer)
                upstream.getOutputStream().write(buffer)
                upstream.getOutputStream().flush()
                upstream.shutdownOutput()
            }
        }

        val captured = CopyOnWriteArrayList<CapturedFlow>()
        val recorded = CountDownLatch(1)
        val socks = Socks5CaptureServer(
            tcpConnector = { host, port ->
                assertEquals("echo.example", host)
                assertEquals(443, port)
                Socks5Upstream(
                    socket = Socket("127.0.0.1", echoServer.localPort),
                    connectedIp = "127.0.0.1",
                    resolutionSource = "TEST_RESOLVER",
                )
            },
            udpResolver = { host, port ->
                Socks5UdpTarget(host, port, "127.0.0.1", "TEST_RESOLVER")
            },
            datagramProtector = Socks5DatagramProtector { true },
            trafficSink = Socks5TrafficSink {
                captured += it
                recorded.countDown()
            },
            idleTimeoutMs = 5_000,
        )

        try {
            socks.start()
            Socket("127.0.0.1", socks.port).use { client ->
                client.soTimeout = 5_000
                val input = DataInputStream(client.getInputStream())
                val output = DataOutputStream(client.getOutputStream())

                output.write(byteArrayOf(5, 1, 0))
                output.flush()
                assertEquals(5, input.readUnsignedByte())
                assertEquals(0, input.readUnsignedByte())

                val host = "echo.example".toByteArray(Charsets.US_ASCII)
                output.writeByte(5)
                output.writeByte(Socks5Codec.COMMAND_CONNECT)
                output.writeByte(0)
                output.writeByte(3)
                output.writeByte(host.size)
                output.write(host)
                output.writeShort(443)
                output.flush()

                val reply = ByteArray(10)
                input.readFully(reply)
                assertEquals(0, reply[1].toInt() and 0xff)

                output.write(echoPayload)
                output.flush()
                val response = ByteArray(echoPayload.size)
                input.readFully(response)
                assertArrayEquals(echoPayload, response)
            }

            assertTrue("TCP flow was not recorded", recorded.await(5, TimeUnit.SECONDS))
            val flow = captured.single()
            assertEquals("TCP", flow.transport)
            assertEquals("echo.example", flow.hostname)
            assertEquals(443, flow.port)
            assertEquals("127.0.0.1", flow.connectedIp)
            assertEquals("TEST_RESOLVER", flow.resolutionSource)
            assertEquals(echoPayload.size.toLong(), flow.bytesUploaded)
            assertEquals(echoPayload.size.toLong(), flow.bytesDownloaded)
            assertArrayEquals(echoPayload, flow.requestPreview)
            assertArrayEquals(echoPayload, flow.responsePreview)
            echoThread.join(1_000)
        } finally {
            socks.close()
            echoServer.close()
        }
    }

    @Test
    fun rejectsClientWithoutNoAuthenticationMethod() {
        val captured = CopyOnWriteArrayList<CapturedFlow>()
        val socks = Socks5CaptureServer(
            tcpConnector = { _, _ -> throw AssertionError("Connector must not be called") },
            udpResolver = { host, port -> Socks5UdpTarget(host, port, "127.0.0.1", null) },
            datagramProtector = Socks5DatagramProtector { _: DatagramSocket -> true },
            trafficSink = Socks5TrafficSink { captured += it },
        )

        try {
            socks.start()
            Socket("127.0.0.1", socks.port).use { client ->
                client.soTimeout = 3_000
                client.getOutputStream().write(byteArrayOf(5, 1, 2))
                client.getOutputStream().flush()
                assertEquals(5, client.getInputStream().read())
                assertEquals(255, client.getInputStream().read())
            }
            assertTrue(captured.isEmpty())
        } finally {
            socks.close()
        }
    }
    @Test
    fun udpAssociateRelaysAndRecordsDatagrams() {
        val loopback = InetAddress.getByName("127.0.0.1")
        val udpEcho = DatagramSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(loopback, 0))
            soTimeout = 5_000
        }
        val udpPayload = "kni-phase4-udp".toByteArray()
        val echoThread = thread(isDaemon = true, name = "test-udp-echo") {
            val buffer = ByteArray(2_048)
            val request = DatagramPacket(buffer, buffer.size)
            udpEcho.receive(request)
            // Send a forged reply from the wrong source port before the real peer.
            DatagramSocket(InetSocketAddress(loopback, 0)).use { spoof ->
                val forged = "forged-source".toByteArray()
                spoof.send(DatagramPacket(forged, forged.size, request.address, request.port))
            }
            udpEcho.send(
                DatagramPacket(request.data, request.length, request.address, request.port),
            )
        }

        val captured = CopyOnWriteArrayList<CapturedFlow>()
        val recorded = CountDownLatch(1)
        val socks = Socks5CaptureServer(
            tcpConnector = { _, _ -> throw AssertionError("TCP connector must not be called") },
            udpResolver = { host, port ->
                assertEquals("udp.echo.test", host)
                assertEquals(udpEcho.localPort, port)
                Socks5UdpTarget(host, port, "127.0.0.1", "TEST_RESOLVER")
            },
            datagramProtector = Socks5DatagramProtector { true },
            trafficSink = Socks5TrafficSink {
                captured += it
                recorded.countDown()
            },
        )

        try {
            socks.start()
            val control = Socket("127.0.0.1", socks.port)
            control.soTimeout = 5_000
            val input = DataInputStream(control.getInputStream())
            val output = DataOutputStream(control.getOutputStream())

            output.write(byteArrayOf(5, 1, 0))
            output.flush()
            assertEquals(5, input.readUnsignedByte())
            assertEquals(0, input.readUnsignedByte())

            output.write(byteArrayOf(5, Socks5Codec.COMMAND_UDP_ASSOCIATE.toByte(), 0, 1, 0, 0, 0, 0, 0, 0))
            output.flush()
            assertEquals(5, input.readUnsignedByte())
            assertEquals(Socks5Codec.REPLY_SUCCEEDED, input.readUnsignedByte())
            assertEquals(0, input.readUnsignedByte())
            assertEquals(1, input.readUnsignedByte())
            val relayAddress = ByteArray(4)
            input.readFully(relayAddress)
            val relayPort = input.readUnsignedShort()
            val relayHost = InetAddress.getByAddress(relayAddress)

            DatagramSocket(null).use { clientUdp ->
                clientUdp.bind(InetSocketAddress(loopback, 0))
                clientUdp.soTimeout = 5_000
                val framed = Socks5Codec.encodeUdpPacket("udp.echo.test", udpEcho.localPort, udpPayload)
                clientUdp.send(DatagramPacket(framed, framed.size, relayHost, relayPort))

                val responseBuffer = ByteArray(2_048)
                val responsePacket = DatagramPacket(responseBuffer, responseBuffer.size)
                clientUdp.receive(responsePacket)
                val decoded = Socks5Codec.parseUdpPacket(responsePacket.data, responsePacket.length)
                assertEquals("127.0.0.1", InetAddress.getByName(decoded.destination.host).hostAddress)
                assertEquals(udpEcho.localPort, decoded.destination.port)
                assertArrayEquals(udpPayload, decoded.payload)
            }

            control.close()
            assertTrue("UDP flow was not recorded", recorded.await(5, TimeUnit.SECONDS))
            val flow = captured.single()
            assertEquals("UDP", flow.transport)
            assertEquals("udp.echo.test", flow.hostname)
            assertEquals(udpEcho.localPort, flow.port)
            assertEquals("127.0.0.1", flow.connectedIp)
            assertEquals("TEST_RESOLVER", flow.resolutionSource)
            assertEquals(udpPayload.size.toLong(), flow.bytesUploaded)
            assertEquals(udpPayload.size.toLong(), flow.bytesDownloaded)
            assertArrayEquals(udpPayload, flow.requestPreview)
            assertArrayEquals(udpPayload, flow.responsePreview)
            echoThread.join(1_000)
        } finally {
            socks.close()
            udpEcho.close()
        }
    }

}
