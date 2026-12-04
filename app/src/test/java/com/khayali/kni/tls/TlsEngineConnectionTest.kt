package com.khayali.kni.tls

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLParameters
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TlsEngineConnectionTest {
    @Test
    fun serverModeEngineCompletesTrustedTlsHandshakeAndRelaysPlaintextBothWays() {
        val manager = testManager()
        manager.create()
        val identity = manager.issueServerIdentity("api.example.test")
        val root = manager.exportCertificateDer().inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val clientContext = trustedClientContext(root)
        val serverSocket = ServerSocket(0)
        val serverDone = java.util.concurrent.CountDownLatch(1)
        val serverError = java.util.concurrent.atomic.AtomicReference<Throwable?>(null)
        val serverThread = Thread {
            try {
                serverSocket.accept().use { accepted ->
                    val engine = TlsServerContextFactory().createServerEngine(identity)
                    TlsEngineConnection(accepted, engine).use { tls ->
                        tls.startHandshake()
                        val input = BufferedInputStream(tls.inputStream)
                        val output = BufferedOutputStream(tls.outputStream)
                        val request = ByteArray(5)
                        var offset = 0
                        while (offset < request.size) {
                            val count = input.read(request, offset, request.size - offset)
                            if (count < 0) break
                            offset += count
                        }
                        assertEquals(5, offset)
                        assertEquals("hello", String(request, Charsets.US_ASCII))
                        output.write("world".toByteArray(Charsets.US_ASCII))
                        output.flush()
                        val capturedHello = tls.capturedClientHelloBytes()
                        assertTrue("ClientHello TLS record must be captured", capturedHello.size >= 5)
                        assertEquals("TLS handshake record type", 0x16, capturedHello[0].toInt() and 0xff)
                        assertEquals("TLS record major version", 0x03, capturedHello[1].toInt() and 0xff)
                        val recordLength = ((capturedHello[3].toInt() and 0xff) shl 8) or
                            (capturedHello[4].toInt() and 0xff)
                        assertTrue("TLS record length must be positive", recordLength > 0)
                    }
                }
            } catch (error: Throwable) {
                serverError.set(error)
            } finally {
                serverDone.countDown()
                serverSocket.close()
            }
        }.apply { isDaemon = true; start() }

        clientContext.socketFactory.createSocket("127.0.0.1", serverSocket.localPort).use { raw ->
            val client = raw as SSLSocket
            val parameters = client.sslParameters
            parameters.endpointIdentificationAlgorithm = "HTTPS"
            parameters.serverNames = listOf(SNIHostName("api.example.test"))
            parameters.applicationProtocols = arrayOf("http/1.1")
            client.sslParameters = parameters
            client.startHandshake()
            assertEquals("http/1.1", client.applicationProtocol)
            client.getOutputStream().write("hello".toByteArray(Charsets.US_ASCII))
            client.getOutputStream().flush()
            val response = ByteArray(5)
            var offset = 0
            while (offset < response.size) {
                val count = client.getInputStream().read(response, offset, response.size - offset)
                if (count < 0) break
                offset += count
            }
            assertEquals(5, offset)
            assertEquals("world", String(response, Charsets.US_ASCII))
        }

        assertTrue(serverDone.await(5, java.util.concurrent.TimeUnit.SECONDS))
        serverError.get()?.let { throw AssertionError("Server TLS engine failed", it) }
    }

    private fun trustedClientContext(rootCertificate: java.security.cert.Certificate): SSLContext {
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("kni-test-root", rootCertificate)
        }
        val trustManagers = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(store)
        }
        return SSLContext.getInstance("TLS").apply {
            init(null, trustManagers.trustManagers, SecureRandom())
        }
    }

    private fun testManager(): CertificateAuthorityManager =
        CertificateAuthorityManager(
            store = object : CaMaterialStore {
                private var value: StoredCaMaterial? = null
                override fun read(): StoredCaMaterial? = value
                override fun write(material: StoredCaMaterial) { value = material }
                override fun delete() { value = null }
            },
            privateKeyProtector = object : PrivateKeyProtector {
                private var key: ByteArray? = null
                override fun encrypt(plainText: ByteArray): ByteArray = plainText.clone().also { key = it }
                override fun decrypt(envelope: ByteArray): ByteArray = key?.clone()
                    ?: throw IllegalStateException("No test key")
                override fun deleteKey() { key = null }
            },
            cryptoProvider = BouncyCastleProvider(),
        )
}
