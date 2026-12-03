package com.khayali.kni.vpn

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.net.InetAddress

class Socks5CodecTest {
    @Test
    fun readsIpv4Destination() {
        val input = DataInputStream(ByteArrayInputStream(byteArrayOf(192.toByte(), 0, 2, 10, 0x01, 0xbb.toByte())))
        val destination = Socks5Codec.readDestination(input, 1)
        assertEquals("192.0.2.10", destination.host)
        assertEquals(443, destination.port)
    }

    @Test
    fun readsDomainDestination() {
        val name = "example.test".toByteArray(Charsets.US_ASCII)
        val bytes = byteArrayOf(name.size.toByte()) + name + byteArrayOf(0, 53)
        val destination = Socks5Codec.readDestination(DataInputStream(ByteArrayInputStream(bytes)), 3)
        assertEquals("example.test", destination.host)
        assertEquals(53, destination.port)
    }

    @Test
    fun readsIpv6Destination() {
        val address = InetAddress.getByName("2001:db8::1").address
        val bytes = address + byteArrayOf(1, 0xbb.toByte())
        val destination = Socks5Codec.readDestination(DataInputStream(ByteArrayInputStream(bytes)), 4)
        assertEquals(InetAddress.getByName("2001:db8::1"), InetAddress.getByName(destination.host))
        assertEquals(443, destination.port)
    }

    @Test
    fun acceptsZeroPortForUdpAssociateOnly() {
        val bytes = byteArrayOf(0, 0, 0, 0, 0, 0)
        val destination = Socks5Codec.readDestination(
            DataInputStream(ByteArrayInputStream(bytes)),
            1,
            allowZeroPort = true,
        )
        assertEquals("0.0.0.0", destination.host)
        assertEquals(0, destination.port)
        assertThrows(java.io.IOException::class.java) {
            Socks5Codec.readDestination(DataInputStream(ByteArrayInputStream(bytes)), 1)
        }
    }

    @Test
    fun roundTripsDomainUdpDatagram() {
        val payload = byteArrayOf(1, 2, 3, 4)
        val encoded = Socks5Codec.encodeUdpPacket("dns.example", 53, payload)
        val decoded = Socks5Codec.parseUdpPacket(encoded)
        assertEquals("dns.example", decoded.destination.host)
        assertEquals(53, decoded.destination.port)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun roundTripsIpv6UdpDatagram() {
        val payload = byteArrayOf(0x12, 0x34, 0x56)
        val encoded = Socks5Codec.encodeUdpPacket("2001:db8::1", 5353, payload)
        val decoded = Socks5Codec.parseUdpPacket(encoded)
        assertEquals(InetAddress.getByName("2001:db8::1"), InetAddress.getByName(decoded.destination.host))
        assertEquals(5353, decoded.destination.port)
        assertArrayEquals(payload, decoded.payload)
    }

    @Test
    fun rejectsFragmentedUdpDatagrams() {
        val encoded = Socks5Codec.encodeUdpPacket("192.0.2.1", 53, byteArrayOf(1))
        encoded[2] = 1
        assertThrows(java.io.IOException::class.java) {
            Socks5Codec.parseUdpPacket(encoded)
        }
    }

    @Test
    fun rejectsTruncatedUdpDatagrams() {
        assertThrows(java.io.IOException::class.java) {
            Socks5Codec.parseUdpPacket(byteArrayOf(0, 0, 0))
        }
    }
}
