package dev.velum.ble.wifi

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Deterministic RFC-6455 binary WebSocket server for Plaud SoftAP :8081 fast transfer (#357).
 *
 * Each accepted connection is read and decoded sequentially on one dedicated thread, so every
 * frame received before a peer close or TCP EOF is emitted to [incomingEncryptedFrames] before
 * [WifiTransferServer.PEER_CLOSED_FRAME] can ever fire. Eliminates the selector-vs-worker
 * close-before-decode race in Java-WebSocket.
 */
open class Rfc6455WifiTransferServer internal constructor(
    private val defaultHost: String?,
    private val onSocketAccepted: ((Socket) -> Unit)? = null,
    private val onBindError: ((Throwable) -> Unit)? = null,
) : WifiTransferServer {
    private val incoming = MutableSharedFlow<ByteArray>(extraBufferCapacity = 64)
    private val failures = MutableSharedFlow<String>(extraBufferCapacity = 8)
    private val running = AtomicBoolean(false)
    private val consumerRead = AtomicBoolean(false)
    private val peerClose = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val serverSocketRef = AtomicReference<ServerSocket?>(null)
    private val acceptThreadRef = AtomicReference<Thread?>(null)
    private val clientRef = AtomicReference<ClientConnection?>(null)
    private val activeConnections = Collections.newSetFromMap(ConcurrentHashMap<ClientConnection, Boolean>())
    private val expectedPreamble = AtomicReference(WifiTransferPreamble.defaultToken())

    override suspend fun start(
        port: Int,
        bindHost: String?,
        preamble: ByteArray,
    ) {
        stop()
        consumerRead.set(false)
        expectedPreamble.set(preamble)
        val effectiveHost = bindHost ?: defaultHost
        val address = if (effectiveHost != null) {
            InetSocketAddress(effectiveHost, port)
        } else {
            InetSocketAddress(port)
        }
        val serverSocket = try {
            ServerSocket().apply {
                reuseAddress = true
                bind(address)
            }
        } catch (t: Throwable) {
            onBindError?.invoke(t)
            throw WifiTransferFailure(BIND_FAILURE_CODE)
        }
        serverSocketRef.set(serverSocket)
        running.set(true)
        val acceptThread = Thread({
            while (running.get() && !serverSocket.isClosed) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: Throwable) {
                    break
                }
                if (!running.get()) {
                    runCatching { socket.close() }
                    break
                }
                val conn = ClientConnection(socket)
                activeConnections.add(conn)
                Thread({
                    serveConnection(conn)
                }, "velum-ws-conn-$port").apply {
                    isDaemon = true
                    start()
                }
            }
        }, "velum-ws-accept-$port").apply {
            isDaemon = true
            start()
        }
        acceptThreadRef.set(acceptThread)
    }

    override suspend fun stop() {
        running.set(false)
        peerClose.coroutineContext.cancelChildren()
        clientRef.getAndSet(null)?.closeQuietly()
        activeConnections.toList().forEach { it.closeQuietly() }
        activeConnections.clear()
        serverSocketRef.getAndSet(null)?.let { s -> runCatching { s.close() } }
        acceptThreadRef.getAndSet(null)?.let { t ->
            runCatching { t.join(500) }
        }
    }

    override fun incomingEncryptedFrames(): Flow<ByteArray> = incoming.asSharedFlow()

    override fun pathFailures(): Flow<String> = failures.asSharedFlow()

    override suspend fun sendEncryptedFrame(bytes: ByteArray) {
        val client = clientRef.get()
            ?: error("No authenticated Wi-Fi WebSocket client on :${WifiTransferServer.DEFAULT_PORT}")
        require(bytes.size <= MAX_FRAME_BYTES) { "Frame exceeds $MAX_FRAME_BYTES" }
        client.sendBinaryFrame(bytes)
    }

    private fun serveConnection(conn: ClientConnection) {
        try {
            onSocketAccepted?.invoke(conn.socket)
            val input = BufferedInputStream(conn.socket.getInputStream(), 64 * 1024)
            val output = conn.socket.getOutputStream()
            if (!performHandshake(input, output)) {
                conn.closeQuietly()
                return
            }
            readLoop(conn, input)
        } catch (_: Throwable) {
            // Connection closed or errored; cleanup and peer-close signaling happen below.
        } finally {
            conn.closeQuietly()
            activeConnections.remove(conn)
            // Only the authenticated peer counts; a superseded or unauthenticated close changes nothing.
            if (clientRef.compareAndSet(conn, null) && running.get()) {
                when {
                    // After every frame already decoded and emitted on this thread.
                    incoming.subscriptionCount.value > 0 ->
                        peerClose.launch { incoming.emit(WifiTransferServer.PEER_CLOSED_FRAME) }
                    !consumerRead.get() ->
                        failures.tryEmit(WifiTransferServer.FAILURE_PEER_CLOSED)
                }
            }
        }
    }

    private fun performHandshake(input: InputStream, output: OutputStream): Boolean {
        val headerBytes = ByteArrayOutputStream(512)
        var matched = 0
        while (headerBytes.size() < MAX_HANDSHAKE_BYTES) {
            val b = input.read()
            if (b == -1) return false
            headerBytes.write(b)
            matched = when {
                (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                (matched == 1 || matched == 3) && b == '\n'.code -> matched + 1
                b == '\r'.code -> 1
                else -> 0
            }
            if (matched == 4) break
        }
        if (matched != 4) return false
        val request = headerBytes.toString(Charsets.ISO_8859_1.name())
        val key = WS_KEY_REGEX.find(request)?.groupValues?.get(1)?.trim() ?: return false
        val accept = Base64.getEncoder().encodeToString(
            MessageDigest.getInstance("SHA-1")
                .digest("$key$WS_GUID".toByteArray(Charsets.US_ASCII)),
        )
        val response = "HTTP/1.1 101 Switching Protocols\r\n" +
            "Upgrade: websocket\r\n" +
            "Connection: Upgrade\r\n" +
            "Sec-WebSocket-Accept: $accept\r\n\r\n"
        output.write(response.toByteArray(Charsets.US_ASCII))
        output.flush()
        return true
    }

    private fun readLoop(conn: ClientConnection, input: InputStream) {
        var fragmentBuffer: ByteArrayOutputStream? = null
        var fragmentIsBinary = false
        while (running.get() && !conn.isClosed) {
            val b0 = input.read()
            if (b0 == -1) break
            val b1 = input.read()
            if (b1 == -1) break
            val fin = (b0 and 0x80) != 0
            val opcode = b0 and 0x0F
            val masked = (b1 and 0x80) != 0
            val len7 = b1 and 0x7F
            val payloadLen: Long = when (len7) {
                126 -> {
                    val hi = input.read()
                    val lo = input.read()
                    if (hi == -1 || lo == -1) break
                    ((hi shl 8) or lo).toLong()
                }
                127 -> {
                    val buf = ByteArray(8)
                    if (!readExact(input, buf)) break
                    var v = 0L
                    for (i in 0 until 8) v = (v shl 8) or (buf[i].toLong() and 0xFFL)
                    v
                }
                else -> len7.toLong()
            }
            if (payloadLen < 0L || payloadLen > MAX_FRAME_BYTES.toLong()) {
                conn.sendClose(1009, "frame_too_large")
                break
            }
            val maskKey = if (masked) {
                ByteArray(4).also { if (!readExact(input, it)) return }
            } else {
                null
            }
            val payload = ByteArray(payloadLen.toInt())
            if (payload.isNotEmpty() && !readExact(input, payload)) break
            if (maskKey != null) {
                for (i in payload.indices) {
                    payload[i] = (payload[i].toInt() xor maskKey[i and 3].toInt()).toByte()
                }
            }
            when (opcode) {
                OP_CLOSE -> {
                    val code = if (payload.size >= 2) {
                        ((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)
                    } else {
                        1000
                    }
                    conn.sendClose(code, "")
                    break
                }
                OP_PING -> conn.sendControlFrame(OP_PONG, payload)
                OP_PONG -> Unit
                OP_TEXT -> {
                    // Plaud transfer is binary-only; ignore text frames.
                    fragmentBuffer = null
                    fragmentIsBinary = false
                }
                OP_BINARY -> {
                    if (fin) {
                        fragmentBuffer = null
                        fragmentIsBinary = false
                        if (!handleBinaryMessage(conn, payload)) break
                    } else {
                        fragmentBuffer = ByteArrayOutputStream(payload.size).apply { write(payload) }
                        fragmentIsBinary = true
                    }
                }
                OP_CONTINUATION -> {
                    val buf = fragmentBuffer
                    if (fragmentIsBinary && buf != null) {
                        if (buf.size() + payload.size > MAX_FRAME_BYTES) {
                            conn.sendClose(1009, "frame_too_large")
                            break
                        }
                        buf.write(payload)
                        if (fin) {
                            val full = buf.toByteArray()
                            fragmentBuffer = null
                            fragmentIsBinary = false
                            if (!handleBinaryMessage(conn, full)) break
                        }
                    }
                }
                else -> {
                    conn.sendClose(1002, "unsupported_opcode")
                    break
                }
            }
        }
    }

    /** Returns false if the connection should terminate immediately. */
    private fun handleBinaryMessage(conn: ClientConnection, bytes: ByteArray): Boolean {
        if (clientRef.get() !== conn) {
            if (WifiTransferPreamble.matches(bytes, expectedPreamble.get())) {
                clientRef.getAndSet(conn)?.sendClose(1001, "superseded")
            } else {
                conn.sendClose(1008, "preamble_mismatch")
                return false
            }
            return true
        }
        if (bytes.size > MAX_FRAME_BYTES) {
            conn.sendClose(1009, "frame_too_large")
            return false
        }
        if (incoming.subscriptionCount.value > 0) consumerRead.set(true)
        if (!incoming.tryEmit(bytes)) {
            failures.tryEmit(WifiTransferServer.FAILURE_FRAME_OVERFLOW)
            conn.sendClose(1013, "overloaded")
            return false
        }
        return true
    }

    private fun readExact(input: InputStream, dest: ByteArray): Boolean {
        var offset = 0
        while (offset < dest.size) {
            val n = input.read(dest, offset, dest.size - offset)
            if (n == -1) return false
            offset += n
        }
        return true
    }

    private class ClientConnection(val socket: Socket) {
        private val writeLock = Any()
        private val closed = AtomicBoolean(false)
        val isClosed: Boolean get() = closed.get() || socket.isClosed

        fun sendBinaryFrame(payload: ByteArray) {
            writeFrame(OP_BINARY, payload)
        }

        fun sendControlFrame(opcode: Int, payload: ByteArray) {
            runCatching { writeFrame(opcode, payload) }
        }

        fun sendClose(code: Int, reason: String) {
            val reasonBytes = reason.toByteArray(Charsets.UTF_8)
            val payload = ByteArray(2 + reasonBytes.size)
            payload[0] = ((code ushr 8) and 0xFF).toByte()
            payload[1] = (code and 0xFF).toByte()
            reasonBytes.copyInto(payload, destinationOffset = 2)
            runCatching { writeFrame(OP_CLOSE, payload) }
            closeQuietly()
        }

        fun closeQuietly() {
            if (closed.compareAndSet(false, true)) {
                runCatching { socket.close() }
            }
        }

        private fun writeFrame(opcode: Int, payload: ByteArray) {
            synchronized(writeLock) {
                if (socket.isClosed) throw EOFException("Socket closed")
                val out = socket.getOutputStream()
                out.write(0x80 or (opcode and 0x0F))
                val len = payload.size
                when {
                    len <= 125 -> out.write(len)
                    len <= 0xFFFF -> {
                        out.write(126)
                        out.write((len ushr 8) and 0xFF)
                        out.write(len and 0xFF)
                    }
                    else -> {
                        out.write(127)
                        val longLen = len.toLong()
                        for (shift in 56 downTo 0 step 8) {
                            out.write(((longLen ushr shift) and 0xFFL).toInt())
                        }
                    }
                }
                if (payload.isNotEmpty()) out.write(payload)
                out.flush()
            }
        }
    }

    companion object {
        const val MAX_FRAME_BYTES: Int = 8 * 1024 * 1024
        const val BIND_FAILURE_CODE: String = "wifi_bind_failed"
        private const val MAX_HANDSHAKE_BYTES = 16 * 1024
        private const val WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"
        private val WS_KEY_REGEX = Regex("(?im)^Sec-WebSocket-Key\\s*:\\s*(.+)\\r?$")
        private const val OP_CONTINUATION = 0x0
        private const val OP_TEXT = 0x1
        private const val OP_BINARY = 0x2
        private const val OP_CLOSE = 0x8
        private const val OP_PING = 0x9
        private const val OP_PONG = 0xA
    }
}
