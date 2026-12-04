package com.khayali.kni.tls

import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLEngineResult

/**
 * Blocking InputStream/OutputStream facade over a server-mode SSLEngine attached to
 * an already accepted TCP socket. The application data stream remains HTTP/1.x only.
 */
class TlsEngineConnection(
    private val socket: Socket,
    private val engine: SSLEngine,
    private val networkInput: InputStream = socket.getInputStream(),
    private val networkOutput: OutputStream = socket.getOutputStream(),
    private val maxClientHelloCaptureBytes: Int = 64 * 1024,
) : Closeable {
    private val engineLock = Any()
    private val readLock = Any()
    private val writeLock = Any()
    private val started = AtomicBoolean(false)
    private val closed = AtomicBoolean(false)
    private val clientHelloCapture = ByteArrayOutputStreamBounded(maxClientHelloCaptureBytes)

    private var encryptedInput = ByteBuffer.allocate(
        (engine.session.packetBufferSize * 2).coerceAtLeast(MIN_NETWORK_BUFFER),
    ).apply { limit(0) }

    private var decryptedInput = ByteBuffer.allocate(
        engine.session.applicationBufferSize.coerceAtLeast(MIN_APPLICATION_BUFFER),
    ).apply { limit(0) }

    private val emptyBuffer = ByteBuffer.allocate(0)

    val inputStream: InputStream = object : InputStream() {
        override fun read(): Int {
            val one = ByteArray(1)
            val count = read(one, 0, 1)
            return if (count < 0) -1 else one[0].toInt() and 0xff
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (offset < 0 || length < 0 || length > buffer.size - offset) {
                throw IndexOutOfBoundsException()
            }
            if (length == 0) return 0
            ensureStarted()
            synchronized(readLock) {
                if (closed.get()) return -1
                while (true) {
                    if (decryptedInput.hasRemaining()) {
                        val count = minOf(length, decryptedInput.remaining())
                        decryptedInput.get(buffer, offset, count)
                        return count
                    }

                    val applicationBuffer = ByteBuffer.allocate(
                        engine.session.applicationBufferSize.coerceAtLeast(MIN_APPLICATION_BUFFER),
                    )
                    val result = synchronized(engineLock) {
                        engine.unwrap(encryptedInput, applicationBuffer)
                    }
                    applicationBuffer.flip()
                    decryptedInput = applicationBuffer

                    if (decryptedInput.hasRemaining()) {
                        continue
                    }

                    when (result.status) {
                        SSLEngineResult.Status.OK -> Unit
                        SSLEngineResult.Status.BUFFER_UNDERFLOW -> {
                            if (!readEncryptedBytes()) {
                                if (engine.isInboundDone) return -1
                                throw EOFException("TCP peer closed before sending TLS close_notify")
                            }
                        }
                        SSLEngineResult.Status.BUFFER_OVERFLOW -> {
                            // The per-call application buffer is sized from the current TLS session.
                            throw SSLExceptionCompat("TLS application buffer overflow")
                        }
                        SSLEngineResult.Status.CLOSED -> return -1
                    }

                    processDelegatedTasks()
                    if (currentHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_WRAP) {
                        sendHandshakeRecords()
                    }
                }
            }
        }

        override fun available(): Int = synchronized(readLock) {
            decryptedInput.remaining()
        }

        override fun close() = this@TlsEngineConnection.close()
    }

    val outputStream: OutputStream = object : OutputStream() {
        override fun write(value: Int) {
            write(byteArrayOf(value.toByte()), 0, 1)
        }

        override fun write(buffer: ByteArray, offset: Int, length: Int) {
            if (offset < 0 || length < 0 || length > buffer.size - offset) {
                throw IndexOutOfBoundsException()
            }
            if (length == 0) return
            ensureStarted()
            synchronized(writeLock) {
                if (closed.get()) throw IOException("TLS connection is closed")
                val source = ByteBuffer.wrap(buffer, offset, length)
                while (source.hasRemaining()) {
                    var destination = ByteBuffer.allocate(
                        engine.session.packetBufferSize.coerceAtLeast(MIN_NETWORK_BUFFER),
                    )
                    val result = synchronized(engineLock) {
                        engine.wrap(source, destination)
                    }
                    if (result.status == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                        destination = ByteBuffer.allocate(destination.capacity() * 2)
                        val retry = synchronized(engineLock) {
                            engine.wrap(source, destination)
                        }
                        handleWrapResult(retry, destination)
                    } else {
                        handleWrapResult(result, destination)
                    }
                    processDelegatedTasks()
                    if (currentHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_WRAP) {
                        sendHandshakeRecords()
                    }
                }
                networkOutput.flush()
            }
        }

        override fun flush() {
            synchronized(writeLock) {
                networkOutput.flush()
            }
        }

        override fun close() = this@TlsEngineConnection.close()
    }

    fun startHandshake() {
        if (!started.compareAndSet(false, true)) return
        synchronized(readLock) {
            while (true) {
                processDelegatedTasks()
                val handshakeStatus = currentHandshakeStatus()
                // Android's public SSLEngine enum does not expose NEED_UNWRAP_AGAIN
                // on every supported API level. Compare the enum name so newer TLS
                // providers retain the state without making the Android build depend
                // on a newer compile-time enum constant.
                when (handshakeStatus.name) {
                    "NEED_WRAP" -> sendHandshakeRecords()
                    "NEED_UNWRAP", "NEED_UNWRAP_AGAIN" -> {
                        if (handshakeStatus.name == "NEED_UNWRAP" && !encryptedInput.hasRemaining()) {
                            if (!readEncryptedBytes()) {
                                throw EOFException("TCP peer closed during TLS handshake")
                            }
                        }
                        val destination = ByteBuffer.allocate(
                            engine.session.applicationBufferSize.coerceAtLeast(MIN_APPLICATION_BUFFER),
                        )
                        val result = synchronized(engineLock) {
                            engine.unwrap(encryptedInput, destination)
                        }
                        destination.flip()
                        if (destination.hasRemaining()) decryptedInput = destination
                        when (result.status) {
                            SSLEngineResult.Status.OK -> Unit
                            SSLEngineResult.Status.BUFFER_UNDERFLOW -> {
                                if (!readEncryptedBytes()) {
                                    throw EOFException("TCP peer closed during TLS handshake")
                                }
                            }
                            SSLEngineResult.Status.BUFFER_OVERFLOW ->
                                throw SSLExceptionCompat("TLS handshake application buffer overflow")
                            SSLEngineResult.Status.CLOSED ->
                                throw SSLExceptionCompat("TLS peer closed during handshake")
                        }
                    }
                    "NEED_TASK" -> processDelegatedTasks()
                    "FINISHED", "NOT_HANDSHAKING" -> return
                    else -> throw SSLExceptionCompat("Unsupported TLS handshake state: ${handshakeStatus.name}")
                }
            }
        }
    }

    fun capturedClientHelloBytes(): ByteArray = clientHelloCapture.toByteArray()

    private fun ensureStarted() {
        if (!started.get()) throw IllegalStateException("Call startHandshake() before using TLS streams")
    }

    private fun currentHandshakeStatus(): SSLEngineResult.HandshakeStatus =
        synchronized(engineLock) { engine.handshakeStatus }

    private fun processDelegatedTasks() {
        while (true) {
            val task = synchronized(engineLock) { engine.delegatedTask } ?: break
            task.run()
        }
    }

    private fun sendHandshakeRecords() {
        synchronized(writeLock) {
            while (currentHandshakeStatus() == SSLEngineResult.HandshakeStatus.NEED_WRAP) {
                var destination = ByteBuffer.allocate(
                    engine.session.packetBufferSize.coerceAtLeast(MIN_NETWORK_BUFFER),
                )
                val result = synchronized(engineLock) {
                    engine.wrap(emptyBuffer, destination)
                }
                if (result.status == SSLEngineResult.Status.BUFFER_OVERFLOW) {
                    destination = ByteBuffer.allocate(destination.capacity() * 2)
                    val retry = synchronized(engineLock) {
                        engine.wrap(emptyBuffer, destination)
                    }
                    handleWrapResult(retry, destination)
                } else {
                    handleWrapResult(result, destination)
                }
                processDelegatedTasks()
            }
            networkOutput.flush()
        }
    }

    private fun handleWrapResult(result: SSLEngineResult, destination: ByteBuffer) {
        when (result.status) {
            SSLEngineResult.Status.OK -> Unit
            SSLEngineResult.Status.CLOSED -> throw IOException("TLS engine has closed its outbound side")
            SSLEngineResult.Status.BUFFER_UNDERFLOW ->
                throw SSLExceptionCompat("Unexpected TLS wrap underflow")
            SSLEngineResult.Status.BUFFER_OVERFLOW ->
                throw SSLExceptionCompat("TLS packet buffer remained too small after retry")
        }
        destination.flip()
        if (destination.hasRemaining()) {
            val bytes = ByteArray(destination.remaining())
            destination.get(bytes)
            networkOutput.write(bytes)
            networkOutput.flush()
        }
    }

    /** Reads another encrypted TLS record fragment, preserving any incomplete bytes. */
    private fun readEncryptedBytes(): Boolean {
        if (!encryptedInput.hasRemaining() && encryptedInput.limit() == encryptedInput.capacity()) {
            val grown = ByteBuffer.allocate(encryptedInput.capacity() * 2)
            encryptedInput.compact()
            grown.put(encryptedInput)
            grown.flip()
            encryptedInput = grown
        } else {
            encryptedInput.compact()
        }

        if (!encryptedInput.hasRemaining()) {
            val grown = ByteBuffer.allocate(encryptedInput.capacity() * 2)
            encryptedInput.flip()
            grown.put(encryptedInput)
            encryptedInput = grown
        }

        val start = encryptedInput.position()
        val count = networkInput.read(
            encryptedInput.array(),
            encryptedInput.position(),
            encryptedInput.remaining(),
        )
        if (count < 0) {
            encryptedInput.flip()
            return encryptedInput.hasRemaining()
        }
        if (count == 0) {
            encryptedInput.flip()
            return encryptedInput.hasRemaining()
        }
        clientHelloCapture.capture(encryptedInput.array(), start, count)
        encryptedInput.position(start + count)
        encryptedInput.flip()
        return true
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        runCatching {
            if (started.get() && !engine.isOutboundDone) {
                engine.closeOutbound()
                synchronized(writeLock) {
                    sendHandshakeRecords()
                }
            }
        }
        runCatching { socket.close() }
    }

    private class ByteArrayOutputStreamBounded(private val maximum: Int) {
        private val output = java.io.ByteArrayOutputStream(minOf(maximum, 4096))
        @Synchronized
        fun capture(bytes: ByteArray, offset: Int, length: Int) {
            val amount = minOf(length, (maximum - output.size()).coerceAtLeast(0))
            if (amount > 0) output.write(bytes, offset, amount)
        }
        @Synchronized
        fun toByteArray(): ByteArray = output.toByteArray()
    }

    private class SSLExceptionCompat(message: String) : IOException(message)

    companion object {
        private const val MIN_NETWORK_BUFFER = 32 * 1024
        private const val MIN_APPLICATION_BUFFER = 32 * 1024
    }
}
