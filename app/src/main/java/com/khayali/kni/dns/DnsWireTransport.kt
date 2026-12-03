package com.khayali.kni.dns

import com.khayali.kni.db.DnsProfileEntity
import com.khayali.kni.net.IpValidator
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.cert.CertificateException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import okhttp3.Dns
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Real DNS transports for UDP, TCP, DNS-over-TLS and RFC 8484 DNS-over-HTTPS.
 * Bootstrap addresses are numeric-only; TLS/HTTPS keeps the configured hostname
 * for SNI and certificate hostname verification.
 */
interface DnsTransport {
    fun query(profile: DnsProfileEntity, query: ByteArray): ByteArray
}

class DnsWireTransport(
    private val networkBinding: DnsNetworkBinding? = null,
) : DnsTransport {
    private val dohClients = ConcurrentHashMap<String, OkHttpClient>()

    override fun query(profile: DnsProfileEntity, query: ByteArray): ByteArray {
        require(query.size in 12..65_535) { "DNS query message size is invalid" }
        return when (DnsProfileProtocol.fromValue(profile.protocol)) {
            DnsProfileProtocol.UDP -> queryUdp(profile, query)
            DnsProfileProtocol.TCP -> queryTcp(profile, query)
            DnsProfileProtocol.DOT -> queryDot(profile, query)
            DnsProfileProtocol.DOH -> queryDoh(profile, query)
            DnsProfileProtocol.SYSTEM -> throw DnsProtocolException(
                "System DNS queries are handled by Android DnsResolver",
            )
        }
    }

    private fun queryUdp(profile: DnsProfileEntity, query: ByteArray): ByteArray {
        val destination = resolveServerAddresses(profile, profile.serverAddress, profile.strictMode).first()
        DatagramSocket(null).use { socket ->
            networkBinding?.bind(socket)
            socket.bind(null)
            socket.soTimeout = profile.timeoutMs
            // Connected UDP filters packets from any source other than the selected resolver.
            socket.connect(InetSocketAddress(destination, profile.port))
            socket.send(DatagramPacket(query, query.size))
            val buffer = ByteArray(65_535)
            val packet = DatagramPacket(buffer, buffer.size)
            socket.receive(packet)
            if (packet.length < 12) throw DnsProtocolException("UDP DNS response is shorter than the DNS header")
            return packet.data.copyOfRange(packet.offset, packet.offset + packet.length)
        }
    }

    private fun queryTcp(profile: DnsProfileEntity, query: ByteArray): ByteArray {
        val destination = resolveServerAddresses(profile, profile.serverAddress, profile.strictMode).first()
        Socket().use { socket ->
            networkBinding?.bind(socket)
            socket.tcpNoDelay = true
            socket.connect(InetSocketAddress(destination, profile.port), profile.timeoutMs)
            socket.soTimeout = profile.timeoutMs
            val output = DataOutputStream(socket.getOutputStream())
            output.writeShort(query.size)
            output.write(query)
            output.flush()

            val input = DataInputStream(socket.getInputStream())
            val length = input.readUnsignedShort()
            if (length < 12) throw DnsProtocolException("TCP DNS response is shorter than the DNS header")
            return ByteArray(length).also { input.readFully(it) }
        }
    }

    private fun queryDot(profile: DnsProfileEntity, query: ByteArray): ByteArray {
        val tlsHost = profile.tlsHostname?.trim()?.takeIf { it.isNotEmpty() }
            ?: profile.serverAddress?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw DnsProtocolException("DoT profile requires a TLS hostname")
        require(!IpValidator.isValidIp(tlsHost)) {
            "DoT TLS hostname must be a DNS name so certificate hostname validation can run"
        }
        val destination = resolveServerAddresses(profile, profile.serverAddress ?: tlsHost, profile.strictMode).first()
        val raw = Socket()
        networkBinding?.bind(raw)
        raw.connect(InetSocketAddress(destination, profile.port), profile.timeoutMs)
        raw.soTimeout = profile.timeoutMs

        try {
            val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
            val ssl = factory.createSocket(raw, tlsHost, profile.port, true) as SSLSocket
            ssl.soTimeout = profile.timeoutMs
            ssl.enabledProtocols = ssl.supportedProtocols.filter {
                it == "TLSv1.3" || it == "TLSv1.2"
            }.toTypedArray()
            val parameters: SSLParameters = ssl.sslParameters
            parameters.endpointIdentificationAlgorithm = "HTTPS"
            parameters.serverNames = listOf(SNIHostName(tlsHost))
            ssl.sslParameters = parameters
            ssl.startHandshake()

            // Android's SSLSocket endpoint-identification is requested above; this
            // second verifier check rejects any provider that did not enforce it.
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(tlsHost, ssl.session)) {
                throw CertificateException("DoT certificate does not match TLS hostname $tlsHost")
            }

            ssl.use {
                val output = DataOutputStream(it.outputStream)
                output.writeShort(query.size)
                output.write(query)
                output.flush()
                val input = DataInputStream(it.inputStream)
                val length = input.readUnsignedShort()
                if (length < 12) throw DnsProtocolException("DoT response is shorter than the DNS header")
                return ByteArray(length).also { response -> input.readFully(response) }
            }
        } catch (error: Exception) {
            runCatching { raw.close() }
            throw error
        }
    }

    private fun queryDoh(profile: DnsProfileEntity, query: ByteArray): ByteArray {
        val url = profile.dohUrl?.trim()?.toHttpUrlOrNull()
            ?: throw DnsProtocolException("DoH profile requires a valid HTTPS URL")
        if (url.scheme != "https") throw DnsProtocolException("DoH endpoint must use HTTPS")

        val tlsHost = profile.tlsHostname?.trim()?.takeIf { it.isNotEmpty() } ?: url.host
        if (!tlsHost.equals(url.host, ignoreCase = true)) {
            throw DnsProtocolException("DoH TLS hostname must match the HTTPS endpoint hostname")
        }
        val bootstrap = parseBootstrapIps(profile.bootstrapIps)
        if (profile.strictMode && bootstrap.isEmpty()) {
            throw DnsProtocolException("Strict DoH requires at least one numeric bootstrap IP")
        }

        val network = networkBinding?.currentNetwork()
        val cacheKey = listOf(
            url.toString(),
            profile.bootstrapIps,
            profile.timeoutMs,
            profile.strictMode,
            network?.networkHandle?.toString().orEmpty(),
        ).joinToString("|")
        val client = dohClients.getOrPut(cacheKey) {
            OkHttpClient.Builder()
                .dns(object : Dns {
                    override fun lookup(hostname: String): List<InetAddress> {
                        if (hostname.equals(url.host, ignoreCase = true) && bootstrap.isNotEmpty()) {
                            return bootstrap
                        }
                        if (hostname.equals(url.host, ignoreCase = true) && profile.strictMode) {
                            throw java.net.UnknownHostException(
                                "Strict DoH profile has no bootstrap IP for ${url.host}",
                            )
                        }
                        return network?.getAllByName(hostname)?.toList()
                            ?: Dns.SYSTEM.lookup(hostname)
                    }
                })
                .connectTimeout(profile.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(profile.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .writeTimeout(profile.timeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .callTimeout((profile.timeoutMs.toLong() * 2L).coerceAtMost(120_000L), TimeUnit.MILLISECONDS)
                .apply {
                    if (network != null) socketFactory(network.socketFactory)
                }
                .build()
        }

        val dnsMediaType = "application/dns-message".toMediaType()
        val request = Request.Builder()
            .url(url)
            .header("Accept", "application/dns-message")
            .post(query.toRequestBody(dnsMediaType))
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw DnsProtocolException("DoH endpoint returned HTTP ${response.code}")
            }
            val body = response.body ?: throw DnsProtocolException("DoH response body is empty")
            val contentType = body.contentType()?.let { "${it.type}/${it.subtype}".lowercase() }
            if (contentType != "application/dns-message") {
                throw DnsProtocolException("DoH response Content-Type must be application/dns-message")
            }
            val bytes = body.bytes()
            if (bytes.size !in 12..65_535) throw DnsProtocolException("DoH response size is invalid")
            return bytes
        }
    }

    private fun resolveServerAddresses(
        profile: DnsProfileEntity,
        hostInput: String?,
        strict: Boolean,
    ): List<InetAddress> {
        val bootstrap = parseBootstrapIps(profile.bootstrapIps)
        if (bootstrap.isNotEmpty()) return bootstrap
        val host = hostInput?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw DnsProtocolException("DNS profile server address is empty")
        if (IpValidator.isValidIp(host)) return listOf(IpValidator.parseNumeric(host))
        if (strict) throw DnsProtocolException("Strict DNS profile requires a numeric bootstrap IP")
        return try {
            val network = networkBinding?.currentNetwork()
            (network?.getAllByName(host)?.toList() ?: InetAddress.getAllByName(host).toList())
                .distinctBy { address -> address.hostAddress }
        } catch (error: Exception) {
            throw DnsProtocolException("System bootstrap lookup failed for $host", error)
        }
    }

    private fun parseBootstrapIps(value: String): List<InetAddress> {
        val tokens = value.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }
        return tokens.map { token ->
            if (!IpValidator.isValidIp(token)) {
                throw DnsProtocolException("Bootstrap entry is not a numeric IPv4/IPv6 address: $token")
            }
            IpValidator.parseNumeric(token)
        }.distinctBy { it.hostAddress }
    }
}
