package com.khayali.kni.tls

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/** Authenticated encryption for the root CA PKCS#8 key bytes. */
class AesGcmPrivateKeyProtector(
    private val keyProvider: AesKeyProvider,
    private val secureRandom: SecureRandom = SecureRandom(),
) : PrivateKeyProtector {

    override fun encrypt(plainText: ByteArray): ByteArray {
        require(plainText.isNotEmpty()) { "Private-key data cannot be empty" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, keyProvider.getOrCreateKey(), secureRandom)
        cipher.updateAAD(ASSOCIATED_DATA)
        val iv = cipher.iv ?: throw GeneralSecurityException("Android Keystore did not return a GCM nonce")
        if (iv.size != GCM_NONCE_BYTES) {
            throw GeneralSecurityException("Unexpected AES-GCM nonce length")
        }
        val encrypted = cipher.doFinal(plainText)
        return ByteBuffer.allocate(2 + iv.size + encrypted.size)
            .put(FORMAT_VERSION)
            .put(iv.size.toByte())
            .put(iv)
            .put(encrypted)
            .array()
    }

    override fun decrypt(envelope: ByteArray): ByteArray {
        if (envelope.size < 2 + GCM_NONCE_BYTES + GCM_TAG_BYTES) {
            throw GeneralSecurityException("Encrypted KNI CA key envelope is truncated")
        }
        val buffer = ByteBuffer.wrap(envelope)
        val version = buffer.get()
        if (version != FORMAT_VERSION) {
            throw GeneralSecurityException("Encrypted KNI CA key envelope version is unsupported")
        }
        val nonceLength = buffer.get().toInt() and 0xff
        if (nonceLength != GCM_NONCE_BYTES || buffer.remaining() <= nonceLength + GCM_TAG_BYTES - 1) {
            throw GeneralSecurityException("Encrypted KNI CA key envelope is invalid")
        }
        val iv = ByteArray(nonceLength)
        buffer.get(iv)
        val ciphertext = ByteArray(buffer.remaining())
        buffer.get(ciphertext)

        val key = keyProvider.getExistingKey()
            ?: throw GeneralSecurityException("The Android Keystore key for the KNI CA is missing")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        cipher.updateAAD(ASSOCIATED_DATA)
        return cipher.doFinal(ciphertext)
    }

    override fun deleteKey() = keyProvider.deleteKey()

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val FORMAT_VERSION: Byte = 1
        private const val GCM_NONCE_BYTES = 12
        private const val GCM_TAG_BITS = 128
        private const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        private val ASSOCIATED_DATA =
            "KNI-LOCAL-CA-PRIVATE-KEY-V1".toByteArray(Charsets.US_ASCII)
    }
}
