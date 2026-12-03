package com.khayali.kni.vpn

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress

internal data class Socks5Destination(val host: String, val port: Int)

internal data class Socks5UdpMessage(
    val destination: Socks5Destination,
    val payload: ByteArray,
)

internal object Socks5Codec {
    const val VERSION = 5
    const val METHOD_NO_AUTH = 0
    const val METHOD_UNACCEPTABLE = 0xff
    const val COMMAND_CONNECT = 1
    const val COMMAND_UDP_ASSOCIATE = 3
    const val REPLY_SUCCEEDED = 0
    const val REPLY_GENERAL_FAILURE = 1
    const val REPLY_NETWORK_UNREACHABLE = 3
    const val REPLY_HOST_UNREACHABLE = 4
    const val REPLY_CONNECTION_REFUSED = 5
    const val REPLY_COMMAND_NOT_SUPPORTED = 7
    const val REPLY_ADDRESS_TYPE_NOT_SUPPORTED = 8

    private const val ATYP_IPV4 = 1
    private const val ATYP_DOMAIN = 3
    private const val ATYP_IPV6 = 4

    fun readDestination(
        input: DataInputStream,
        addressType: Int,
        allowZeroPort: Boolean = false,
    ): Socks5Destination {
        val host = when (addressType) {
            ATYP_IPV4 -> InetAddress.getByAddress(ByteArray(4).also { input.readFully(it) }).hostAddress
            ATYP_IPV6 -> InetAddress.getByAddress(ByteArray(16).also { input.readFully(it) }).hostAddress
            ATYP_DOMAIN -> {
                val length = input.readUnsignedByte()
                if (length == 0) throw IOException("SOCKS5 domain name is empty")
                val bytes = ByteArray(length)
                input.readFully(bytes)
                if (bytes.any { (it.toInt() and 0xff) !in 0x21..0x7e }) {
                    throw IOException("SOCKS5 domain contains non-printable or non-ASCII bytes")
                }
                String(bytes, Charsets.US_ASCII)
            }
            else -> throw UnsupportedAddressTypeException("Unsupported SOCKS5 address type: $addressType")
        }
        val port = input.readUnsignedShort()
        if (port == 0 && !allowZeroPort) throw IOException("SOCKS5 destination port must not be zero")
        return Socks5Destination(host, port)
    }

    fun parseUdpPacket(packet: ByteArray, length: Int = packet.size): Socks5UdpMessage {
        if (length < 4 || length > packet.size) throw IOException("Truncated SOCKS5 UDP packet")
        val input = DataInputStream(ByteArrayInputStream(packet, 0, length))
        if (input.readUnsignedShort() != 0) throw IOException("SOCKS5 UDP reserved field is not zero")
        val fragment = input.readUnsignedByte()
        if (fragment != 0) throw IOException("Fragmented SOCKS5 UDP datagrams are not supported")
        val addressType = input.readUnsignedByte()
        val destination = readDestination(input, addressType)
        val payloadLength = input.available()
        if (payloadLength <= 0) throw IOException("SOCKS5 UDP payload is empty")
        val payload = ByteArray(payloadLength)
        input.readFully(payload)
        return Socks5UdpMessage(destination, payload)
    }

    fun encodeUdpPacket(host: String, port: Int, payload: ByteArray): ByteArray {
        require(port in 1..65535) { "Port must be between 1 and 65535" }
        require(payload.isNotEmpty()) { "SOCKS5 UDP payload must not be empty" }
        val outputBytes = ByteArrayOutputStream(payload.size + 32)
        val output = DataOutputStream(outputBytes)
        output.writeShort(0)
        output.writeByte(0)
        writeAddress(output, host)
        output.writeShort(port)
        output.write(payload)
        output.flush()
        return outputBytes.toByteArray()
    }

    fun writeReply(output: DataOutputStream, reply: Int, bindPort: Int = 0) {
        require(reply in 0..255)
        require(bindPort in 0..65535)
        output.writeByte(VERSION)
        output.writeByte(reply)
        output.writeByte(0)
        output.writeByte(ATYP_IPV4)
        output.write(byteArrayOf(0, 0, 0, 0))
        output.writeShort(bindPort)
        output.flush()
    }

    fun writeUdpAssociateReply(output: DataOutputStream, bindPort: Int) {
        require(bindPort in 1..65535)
        output.writeByte(VERSION)
        output.writeByte(REPLY_SUCCEEDED)
        output.writeByte(0)
        output.writeByte(ATYP_IPV4)
        output.write(byteArrayOf(127, 0, 0, 1))
        output.writeShort(bindPort)
        output.flush()
    }

    private fun writeAddress(output: DataOutputStream, host: String) {
        when {
            host.contains(':') -> {
                val address = InetAddress.getByName(host)
                require(address.address.size == 16) { "Invalid IPv6 address" }
                output.writeByte(ATYP_IPV6)
                output.write(address.address)
            }
            host.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}")) -> {
                val address = InetAddress.getByName(host)
                require(address.address.size == 4) { "Invalid IPv4 address" }
                output.writeByte(ATYP_IPV4)
                output.write(address.address)
            }
            else -> {
                val encoded = host.toByteArray(Charsets.US_ASCII)
                require(encoded.isNotEmpty() && encoded.size <= 255) { "Invalid SOCKS5 domain length" }
                output.writeByte(ATYP_DOMAIN)
                output.writeByte(encoded.size)
                output.write(encoded)
            }
        }
    }

    class UnsupportedAddressTypeException(message: String) : IOException(message)
}
