package com.khayali.kni.tls

import java.security.KeyStore
import java.security.SecureRandom
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine

/** Creates a server-mode TLS engine with one hostname-specific leaf certificate. */
class TlsServerContextFactory(
    private val secureRandom: SecureRandom = SecureRandom(),
) {
    fun createServerEngine(identity: TlsServerIdentity): SSLEngine {
        val password = "KNI-ephemeral-server-key".toCharArray()
        val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setKeyEntry(
                "kni-intercept-server",
                identity.privateKey,
                password,
                identity.certificateChain.toTypedArray(),
            )
        }
        val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(keyStore, password)
        }
        val context = SSLContext.getInstance("TLS").apply {
            init(keyManagers.keyManagers, null, secureRandom)
        }
        return context.createSSLEngine(identity.hostname, 443).apply {
            useClientMode = false
            enableSessionCreation = true
            val parameters = sslParameters
            val protocols = supportedProtocols.filter { it == "TLSv1.3" || it == "TLSv1.2" }
            require(protocols.isNotEmpty()) { "The TLS provider has no TLS 1.2+ server protocol" }
            parameters.protocols = protocols.toTypedArray()
            parameters.applicationProtocols = arrayOf("http/1.1")
            sslParameters = parameters
        }
    }
}
