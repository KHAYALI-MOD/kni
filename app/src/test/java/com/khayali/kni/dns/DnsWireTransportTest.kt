package com.khayali.kni.dns

import com.khayali.kni.db.DnsProfileEntity
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsWireTransportTest {
    @Test
    fun sendsAndReceivesUdpDnsDatagramRejectingUnexpectedPeer() {
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val server = DatagramSocket(0, loopback)
        val done = CountDownLatch(1)
        val serverThread = Thread {
            try {
                val buffer = ByteArray(2048)
                val packet = DatagramPacket(buffer, buffer.size)
                server.receive(packet)
                val response = packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
                response[2] = 0x81.toByte()
                response[3] = 0x80.toByte()

                // Send a forged DNS response from a different UDP source port first.
                DatagramSocket().use { spoofSocket ->
                    val spoofed = response.copyOf()
                    spoofed[0] = (spoofed[0].toInt() xor 0x01).toByte()
                    spoofSocket.send(DatagramPacket(spoofed, spoofed.size, packet.socketAddress))
                    Thread.sleep(50)
                }

                // The connected DNS socket must ignore the forged source and accept this peer.
                server.send(DatagramPacket(response, response.size, packet.socketAddress))
            } finally {
                done.countDown()
                server.close()
            }
        }.apply { isDaemon = true; start() }

        val profile = DnsProfileEntity(
            profileKey = "udp-test",
            name = "UDP test",
            protocol = DnsProfileProtocol.UDP.name,
            serverAddress = "127.0.0.1",
            port = server.localPort,
        )
        val query = DnsWireCodec.createQuery("example.com", DnsRecordType.A.code)
        val response = DnsWireTransport().query(profile, query.bytes)

        assertEquals(query.id, ((response[0].toInt() and 0xff) shl 8) or (response[1].toInt() and 0xff))
        assertTrue(response[2].toInt() and 0x80 != 0)
        assertTrue(done.await(5, TimeUnit.SECONDS))
        serverThread.join(1_000)
    }

    @Test
    fun sendsAndReceivesTcpDnsLengthPrefixedMessage() {
        val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
        val server = ServerSocket(0, 1, loopback)
        val done = CountDownLatch(1)
        val serverThread = Thread {
            try {
                server.accept().use { socket ->
                    val input = DataInputStream(socket.getInputStream())
                    val length = input.readUnsignedShort()
                    val query = ByteArray(length)
                    input.readFully(query)
                    query[2] = 0x81.toByte()
                    query[3] = 0x80.toByte()
                    val output = DataOutputStream(socket.getOutputStream())
                    output.writeShort(query.size)
                    output.write(query)
                    output.flush()
                }
            } finally {
                done.countDown()
                server.close()
            }
        }.apply { isDaemon = true; start() }

        val profile = DnsProfileEntity(
            profileKey = "tcp-test",
            name = "TCP test",
            protocol = DnsProfileProtocol.TCP.name,
            serverAddress = "127.0.0.1",
            port = server.localPort,
        )
        val query = DnsWireCodec.createQuery("example.com", DnsRecordType.AAAA.code)
        val response = DnsWireTransport().query(profile, query.bytes)

        assertEquals(query.id, ((response[0].toInt() and 0xff) shl 8) or (response[1].toInt() and 0xff))
        assertTrue(response[2].toInt() and 0x80 != 0)
        assertTrue(done.await(5, TimeUnit.SECONDS))
        serverThread.join(1_000)
    }
}
