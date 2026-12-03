package com.khayali.kni.tls

import android.content.Context
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

/** One-file, atomic storage for the public CA certificate and encrypted private key. */
class AndroidCaMaterialStore(context: Context) : CaMaterialStore {
    private val directory = File(context.noBackupFilesDir, "kni-ca")
    private val file = File(directory, "root-material.bin")

    @Synchronized
    override fun read(): StoredCaMaterial? {
        if (!file.exists()) return null
        if (!file.isFile || file.length() !in 16L..MAX_FILE_BYTES) {
            throw IOException("The stored KNI CA material file is invalid")
        }

        DataInputStream(FileInputStream(file).buffered()).use { input ->
            require(input.readInt() == FILE_MAGIC) { "KNI CA material header is invalid" }
            require(input.readInt() == FILE_VERSION) { "KNI CA material version is unsupported" }
            val certificateLength = input.readInt()
            require(certificateLength in 1..MAX_CERTIFICATE_BYTES) { "Stored CA certificate length is invalid" }
            val certificate = ByteArray(certificateLength)
            input.readFully(certificate)

            val keyLength = input.readInt()
            require(keyLength in 1..MAX_PRIVATE_KEY_BYTES) { "Stored CA key envelope length is invalid" }
            val protectedKey = ByteArray(keyLength)
            input.readFully(protectedKey)
            require(input.read() == -1) { "Stored KNI CA material contains trailing data" }

            return StoredCaMaterial(certificate, protectedKey)
        }
    }

    @Synchronized
    override fun write(material: StoredCaMaterial) {
        require(material.certificateDer.isNotEmpty() && material.certificateDer.size <= MAX_CERTIFICATE_BYTES)
        require(material.protectedPrivateKey.isNotEmpty() && material.protectedPrivateKey.size <= MAX_PRIVATE_KEY_BYTES)
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Could not create the private KNI CA storage directory")
        }

        val bytes = ByteArrayOutputStream().use { buffer ->
            DataOutputStream(buffer).use { output ->
                output.writeInt(FILE_MAGIC)
                output.writeInt(FILE_VERSION)
                output.writeInt(material.certificateDer.size)
                output.write(material.certificateDer)
                output.writeInt(material.protectedPrivateKey.size)
                output.write(material.protectedPrivateKey)
                output.flush()
            }
            buffer.toByteArray()
        }

        val temporary = File(directory, file.name + ".tmp")
        FileOutputStream(temporary).use { output ->
            output.write(bytes)
            output.fd.sync()
        }
        if (file.exists() && !file.delete()) {
            temporary.delete()
            throw IOException("Could not replace the previous KNI CA material")
        }
        if (!temporary.renameTo(file)) {
            temporary.delete()
            throw IOException("Could not atomically save the KNI CA material")
        }
    }

    @Synchronized
    override fun delete() {
        if (file.exists() && !file.delete()) {
            throw IOException("Could not delete the saved KNI CA material")
        }
        if (directory.exists()) directory.delete()
    }

    companion object {
        private const val FILE_MAGIC = 0x4B4E4943 // KNIC
        private const val FILE_VERSION = 1
        private const val MAX_FILE_BYTES = 1_100_000L
        private const val MAX_CERTIFICATE_BYTES = 256 * 1024
        private const val MAX_PRIVATE_KEY_BYTES = 256 * 1024
    }
}
