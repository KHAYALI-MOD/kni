package com.khayali.kni.tls

import java.security.GeneralSecurityException
import java.security.Provider
import java.security.SecureRandom
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class CertificateAuthorityManagerTest {
    @Test
    fun createsSelfSignedRootCaWithSigningUsageAndSha256Fingerprint() {
        val store = MemoryStore()
        val protector = AesGcmPrivateKeyProtector(MemoryAesKeyProvider())
        val manager = manager(store, protector)

        val info = manager.create()
        val certificate = manager.exportCertificateDer().inputStream().use {
            java.security.cert.CertificateFactory.getInstance("X.509")
                .generateCertificate(it) as java.security.cert.X509Certificate
        }

        assertTrue(info.sha256Fingerprint.matches(Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}")))
        assertTrue(certificate.basicConstraints >= 0)
        assertTrue(certificate.keyUsage!![5])
        certificate.verify(certificate.publicKey)
        assertEquals(certificate.subjectX500Principal, certificate.issuerX500Principal)
    }

    @Test
    fun reloadsStoredAuthorityWithoutChangingItsFingerprint() {
        val store = MemoryStore()
        val keyProvider = MemoryAesKeyProvider()
        val manager = manager(store, AesGcmPrivateKeyProtector(keyProvider))
        val created = manager.create()

        val reloaded = manager(store, AesGcmPrivateKeyProtector(keyProvider)).getInfo()

        assertNotNull(reloaded)
        assertEquals(created.sha256Fingerprint, reloaded!!.sha256Fingerprint)
    }

    @Test
    fun issuesDnsServerCertificateWithSanAndRootSignature() {
        val manager = manager(MemoryStore(), AesGcmPrivateKeyProtector(MemoryAesKeyProvider()))
        manager.create()

        val identity = manager.issueServerIdentity("api.example.test")
        val leaf = identity.certificateChain.first()
        val root = identity.certificateChain.last()
        val sans = leaf.subjectAlternativeNames.orEmpty()

        assertEquals("api.example.test", identity.hostname)
        assertTrue(sans.any { it[0] == 2 && it[1] == "api.example.test" })
        assertTrue(leaf.basicConstraints < 0)
        leaf.verify(root.publicKey)
    }

    @Test
    fun issuesIpServerCertificateWithIpAddressSan() {
        val manager = manager(MemoryStore(), AesGcmPrivateKeyProtector(MemoryAesKeyProvider()))
        manager.create()

        val identity = manager.issueServerIdentity("192.0.2.10")
        val leaf = identity.certificateChain.first()

        assertTrue(leaf.subjectAlternativeNames.orEmpty().any { it[0] == 7 })
        leaf.verify(identity.certificateChain.last().publicKey)
    }

    @Test
    fun refusesToSilentlyReplaceIncompleteStoredAuthority() {
        val store = MemoryStore()
        store.write(StoredCaMaterial(byteArrayOf(1, 2, 3), byteArrayOf(4, 5, 6)))
        val manager = manager(store, AesGcmPrivateKeyProtector(MemoryAesKeyProvider()))

        assertThrows(GeneralSecurityException::class.java) { manager.getOrCreate() }
    }

    @Test
    fun aesGcmPrivateKeyEnvelopeRoundTripsAndRejectsTampering() {
        val protector = AesGcmPrivateKeyProtector(MemoryAesKeyProvider(), SecureRandom())
        val original = "PKCS8-private-key-test-material".toByteArray()
        val encrypted = protector.encrypt(original)

        assertArrayEquals(original, protector.decrypt(encrypted))
        val tampered = encrypted.clone()
        tampered[tampered.lastIndex] = (tampered.last().toInt() xor 1).toByte()
        assertThrows(GeneralSecurityException::class.java) { protector.decrypt(tampered) }
    }

    private fun manager(
        store: CaMaterialStore,
        protector: PrivateKeyProtector,
    ) = CertificateAuthorityManager(
        store = store,
        privateKeyProtector = protector,
        cryptoProvider = BouncyCastleProvider(),
    )

    private class MemoryStore : CaMaterialStore {
        private var material: StoredCaMaterial? = null

        override fun read(): StoredCaMaterial? = material?.copy(
            certificateDer = material!!.certificateDer.clone(),
            protectedPrivateKey = material!!.protectedPrivateKey.clone(),
        )

        override fun write(material: StoredCaMaterial) {
            this.material = material.copy(
                certificateDer = material.certificateDer.clone(),
                protectedPrivateKey = material.protectedPrivateKey.clone(),
            )
        }

        override fun delete() {
            material = null
        }
    }

    private class MemoryAesKeyProvider : AesKeyProvider {
        private var key: SecretKey? = null

        override fun getOrCreateKey(): SecretKey =
            getExistingKey() ?: SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES")
                .also { key = it }

        override fun getExistingKey(): SecretKey? = key

        override fun deleteKey() {
            key = null
        }
    }
}
