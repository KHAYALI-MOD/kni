package com.khayali.kni.tls

import com.khayali.kni.net.IpValidator
import java.net.IDN
import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec
import java.math.BigInteger
import java.util.Calendar
import java.util.Date
import java.util.Locale
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x500.X500NameBuilder
import org.bouncycastle.asn1.x500.style.BCStyle
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509ExtensionUtils
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

data class CaAuthorityInfo(
    val subject: String,
    val serialHex: String,
    val notBeforeMillis: Long,
    val notAfterMillis: Long,
    val sha256Fingerprint: String,
)

data class TlsServerIdentity(
    val hostname: String,
    val privateKey: PrivateKey,
    val certificateChain: List<X509Certificate>,
)

class CertificateAuthorityManager(
    private val store: CaMaterialStore,
    private val privateKeyProtector: PrivateKeyProtector,
    private val secureRandom: SecureRandom = SecureRandom(),
    private val cryptoProvider: java.security.Provider = BouncyCastleProvider(),
) {
    @Synchronized
    fun getInfo(): CaAuthorityInfo? {
        val material = store.read() ?: return null
        val authority = loadAuthority(material)
        return toInfo(authority.certificate)
    }

    @Synchronized
    fun getOrCreate(): CaAuthorityInfo = getInfo() ?: create()

    @Synchronized
    fun create(): CaAuthorityInfo {
        if (store.read() != null) {
            throw IllegalStateException("A KNI root CA already exists. Load it or explicitly regenerate it.")
        }

        val keyPair = generateRsaKeyPair()
        val certificate = createRootCertificate(keyPair)
        val protectedKey = privateKeyProtector.encrypt(keyPair.private.encoded)
        store.write(StoredCaMaterial(certificate.encoded, protectedKey))

        val verified = loadAuthority(store.read() ?: throw GeneralSecurityException("Saved KNI CA material is missing"))
        return toInfo(verified.certificate)
    }

    @Synchronized
    fun exportCertificateDer(): ByteArray {
        val material = store.read() ?: throw IllegalStateException("Create a KNI root CA first")
        return loadAuthority(material).certificate.encoded
    }

    @Synchronized
    fun exportCertificatePem(): String {
        val base64 = java.util.Base64.getMimeEncoder(64, byteArrayOf(10))
            .encodeToString(exportCertificateDer())
        return "-----BEGIN CERTIFICATE-----\n" + base64 + "\n-----END CERTIFICATE-----\n"
    }

    @Synchronized
    fun issueServerIdentity(hostname: String): TlsServerIdentity {
        val normalizedHost = normalizeHostname(hostname)
        val authority = loadAuthority(
            store.read() ?: throw IllegalStateException("Create a KNI root CA first"),
        )
        val leafKeyPair = generateRsaKeyPair()
        val now = System.currentTimeMillis()
        val notBefore = Date(now - CLOCK_SKEW_MILLIS)
        val notAfter = Date(now + LEAF_VALIDITY_MILLIS)
        val subject = X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.CN, normalizedHost)
            .build()
        val issuer = org.bouncycastle.cert.jcajce.JcaX509CertificateHolder(authority.certificate).subject

        val builder = JcaX509v3CertificateBuilder(
            issuer,
            newSerial(),
            notBefore,
            notAfter,
            subject,
            leafKeyPair.public,
        )
        val extensionUtils = JcaX509ExtensionUtils()
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(false))
        builder.addExtension(
            Extension.keyUsage,
            true,
            KeyUsage(KeyUsage.digitalSignature or KeyUsage.keyEncipherment),
        )
        builder.addExtension(
            Extension.extendedKeyUsage,
            false,
            ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth),
        )
        builder.addExtension(
            Extension.subjectKeyIdentifier,
            false,
            extensionUtils.createSubjectKeyIdentifier(leafKeyPair.public),
        )
        builder.addExtension(
            Extension.authorityKeyIdentifier,
            false,
            extensionUtils.createAuthorityKeyIdentifier(authority.certificate),
        )
        builder.addExtension(
            Extension.subjectAlternativeName,
            false,
            GeneralNames(createSubjectAlternativeName(normalizedHost)),
        )

        val leaf = signCertificate(builder, authority.privateKey)
        leaf.checkValidity(Date())
        leaf.verify(authority.certificate.publicKey)
        return TlsServerIdentity(
            hostname = normalizedHost,
            privateKey = leafKeyPair.private,
            certificateChain = listOf(leaf, authority.certificate),
        )
    }

    @Synchronized
    fun delete() {
        store.delete()
        privateKeyProtector.deleteKey()
    }

    private fun loadAuthority(material: StoredCaMaterial): LoadedAuthority {
        val certificate = CertificateFactory.getInstance("X.509")
            .generateCertificate(material.certificateDer.inputStream()) as X509Certificate
        certificate.checkValidity(Date())
        if (certificate.basicConstraints < 0) {
            throw GeneralSecurityException("The stored KNI root certificate is not a CA")
        }
        val usage = certificate.keyUsage
        if (usage == null || usage.size <= 5 || !usage[5]) {
            throw GeneralSecurityException("The stored KNI root certificate lacks keyCertSign usage")
        }
        certificate.verify(certificate.publicKey)

        val pkcs8 = privateKeyProtector.decrypt(material.protectedPrivateKey)
        val privateKey = KeyFactory.getInstance("RSA").generatePrivate(PKCS8EncodedKeySpec(pkcs8))
        verifyKeyPair(certificate, privateKey)
        return LoadedAuthority(certificate, privateKey)
    }

    private fun createRootCertificate(keyPair: KeyPair): X509Certificate {
        val now = System.currentTimeMillis()
        val notBefore = Date(now - CLOCK_SKEW_MILLIS)
        val calendar = Calendar.getInstance().apply {
            timeInMillis = now
            add(Calendar.YEAR, ROOT_VALIDITY_YEARS)
        }
        val subject = X500NameBuilder(BCStyle.INSTANCE)
            .addRDN(BCStyle.O, "Khayali")
            .addRDN(BCStyle.OU, "Network Inspector")
            .addRDN(BCStyle.CN, "KNI Local Root CA")
            .build()

        val builder = JcaX509v3CertificateBuilder(
            subject,
            newSerial(),
            notBefore,
            calendar.time,
            subject,
            keyPair.public,
        )
        val extensionUtils = JcaX509ExtensionUtils()
        builder.addExtension(Extension.basicConstraints, true, BasicConstraints(0))
        builder.addExtension(
            Extension.keyUsage,
            true,
            KeyUsage(KeyUsage.keyCertSign or KeyUsage.cRLSign),
        )
        builder.addExtension(
            Extension.subjectKeyIdentifier,
            false,
            extensionUtils.createSubjectKeyIdentifier(keyPair.public),
        )
        builder.addExtension(
            Extension.authorityKeyIdentifier,
            false,
            extensionUtils.createAuthorityKeyIdentifier(keyPair.public),
        )
        val certificate = signCertificate(builder, keyPair.private)
        certificate.checkValidity(Date())
        certificate.verify(keyPair.public)
        return certificate
    }

    private fun signCertificate(
        builder: JcaX509v3CertificateBuilder,
        signingKey: PrivateKey,
    ): X509Certificate {
        val signer = JcaContentSignerBuilder(SIGNATURE_ALGORITHM)
            .setProvider(cryptoProvider)
            .build(signingKey)
        val holder: X509CertificateHolder = builder.build(signer)
        return JcaX509CertificateConverter()
            .setProvider(cryptoProvider)
            .getCertificate(holder)
    }

    private fun generateRsaKeyPair(): KeyPair = KeyPairGenerator.getInstance("RSA").apply {
        initialize(RSA_KEY_SIZE, secureRandom)
    }.generateKeyPair()

    private fun newSerial(): BigInteger =
        BigInteger(SERIAL_BITS, secureRandom).max(BigInteger.ONE)

    private fun verifyKeyPair(certificate: X509Certificate, privateKey: PrivateKey) {
        val challenge = "KNI local CA key-pair verification".toByteArray(Charsets.US_ASCII)
        val signer = Signature.getInstance(SIGNATURE_ALGORITHM)
        signer.initSign(privateKey, secureRandom)
        signer.update(challenge)
        val signature = signer.sign()

        val verifier = Signature.getInstance(SIGNATURE_ALGORITHM)
        verifier.initVerify(certificate.publicKey)
        verifier.update(challenge)
        if (!verifier.verify(signature)) {
            throw GeneralSecurityException("Stored KNI CA private key does not match its certificate")
        }
    }

    private fun createSubjectAlternativeName(hostname: String): GeneralName {
        return if (IpValidator.isValidIp(hostname)) {
            GeneralName(
                GeneralName.iPAddress,
                DEROctetString(IpValidator.parseNumeric(hostname).address),
            )
        } else {
            GeneralName(GeneralName.dNSName, hostname)
        }
    }

    private fun normalizeHostname(input: String): String {
        val value = input.trim().removeSuffix(".")
        require(value.isNotEmpty() && value.length <= 253 && !value.contains('*')) {
            "Enter one DNS hostname or IP address; wildcards are not allowed for a leaf certificate."
        }
        if (IpValidator.isValidIp(value)) return value
        val ascii = IDN.toASCII(value, IDN.USE_STD3_ASCII_RULES).lowercase(Locale.ROOT)
        require(ascii.length <= 253) { "The DNS hostname is too long" }
        val labels = ascii.split('.')
        require(labels.all { it.isNotEmpty() && it.length <= 63 }) { "The DNS hostname is invalid" }
        return ascii
    }

    private fun toInfo(certificate: X509Certificate): CaAuthorityInfo {
        val fingerprint = MessageDigest.getInstance("SHA-256")
            .digest(certificate.encoded)
            .joinToString(":") { "%02X".format(Locale.ROOT, it.toInt() and 0xff) }
        return CaAuthorityInfo(
            subject = certificate.subjectX500Principal.name,
            serialHex = certificate.serialNumber.toString(16).uppercase(Locale.ROOT),
            notBeforeMillis = certificate.notBefore.time,
            notAfterMillis = certificate.notAfter.time,
            sha256Fingerprint = fingerprint,
        )
    }

    private data class LoadedAuthority(
        val certificate: X509Certificate,
        val privateKey: PrivateKey,
    )

    companion object {
        private const val RSA_KEY_SIZE = 2048
        private const val SERIAL_BITS = 159
        private const val ROOT_VALIDITY_YEARS = 10
        private const val CLOCK_SKEW_MILLIS = 5 * 60 * 1000L
        private const val LEAF_VALIDITY_MILLIS = 30L * 24 * 60 * 60 * 1000
        private const val SIGNATURE_ALGORITHM = "SHA256withRSA"
    }
}
