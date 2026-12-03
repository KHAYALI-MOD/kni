package com.khayali.kni.tls

data class StoredCaMaterial(
    val certificateDer: ByteArray,
    val protectedPrivateKey: ByteArray,
)

/** Stores the public certificate and an encrypted PKCS#8 private-key envelope. */
interface CaMaterialStore {
    fun read(): StoredCaMaterial?
    fun write(material: StoredCaMaterial)
    fun delete()
}

interface PrivateKeyProtector {
    fun encrypt(plainText: ByteArray): ByteArray
    fun decrypt(envelope: ByteArray): ByteArray
    fun deleteKey()
}
