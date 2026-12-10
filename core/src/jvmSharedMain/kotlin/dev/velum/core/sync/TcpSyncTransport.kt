package dev.velum.core.sync

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext

/**
 * Length-prefixed TCP [SyncTransportLink] shared across Android and Desktop (`jvmSharedMain`, #66).
 * Every frame is `u32Be length || payload`, capped at [MAX_FRAME_BYTES] (4 MiB).
 */
class TcpSyncLink(
    private val socket: Socket,
    initialMaxFrameBytes: Int = MAX_FRAME_BYTES,
) : SyncTransportLink {
    @Volatile
    var maxFrameBytes: Int = initialMaxFrameBytes

    private val input = DataInputStream(socket.getInputStream())
    private val output = DataOutputStream(socket.getOutputStream())

    override suspend fun sendFrame(frame: ByteArray) = withContext(Dispatchers.IO) {
        require(frame.size <= MAX_FRAME_BYTES) { "Sync frame exceeds limit (${frame.size} bytes)" }
        output.writeInt(frame.size)
        output.write(frame)
        output.flush()
    }

    override suspend fun receiveFrame(): ByteArray? = withContext(Dispatchers.IO) {
        val len = try {
            input.readInt()
        } catch (_: EOFException) {
            return@withContext null
        }
        val limit = maxFrameBytes
        if (len < 0 || len > limit) {
            throw SyncAuthException("Invalid sync frame length: $len (limit=$limit)")
        }
        val buf = ByteArray(len)
        input.readFully(buf)
        buf
    }

    override suspend fun close() = withContext(Dispatchers.IO) {
        runCatching { socket.close() }
        Unit
    }

    companion object {
        const val MAX_HANDSHAKE_FRAME_BYTES = 4 * 1024
        const val MAX_FRAME_BYTES = 4 * 1024 * 1024
    }
}

/**
 * LAN TCP sync server accepting mutually authenticated paired peers (#66).
 */
class TcpSyncServer(
    private val peerStore: PairedPeerStore,
    private val engine: SyncEngine,
    private val displayName: String = "Velum Desktop",
    private val port: Int = 0,
    private val audioOffersProvider: () -> List<ChunkedAudioProtocol.Message.Offer> = { emptyList() },
    private val onSyncComplete: (PairedPeer, SyncMergeReport) -> Unit = { _, _ -> },
    private val onSyncError: (Throwable) -> Unit = {},
) {
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null
    private val running = AtomicBoolean(false)
    private val clientSlots = Semaphore(MAX_CONCURRENT_CLIENTS)
    private val activeSockets = Collections.synchronizedSet(mutableSetOf<Socket>())

    val boundPort: Int get() = serverSocket?.localPort ?: -1

    fun start(scope: CoroutineScope): Int {
        check(running.compareAndSet(false, true)) { "TcpSyncServer already running" }
        val ss = ServerSocket(port)
        serverSocket = ss
        acceptJob = scope.launch(Dispatchers.IO) {
            val identity = peerStore.getOrCreateIdentity(displayName)
            while (running.get() && !ss.isClosed) {
                val client = try {
                    ss.accept()
                } catch (_: Exception) {
                    break
                }
                if (!clientSlots.tryAcquire()) {
                    runCatching { client.close() }
                    continue
                }
                activeSockets.add(client)
                launch(Dispatchers.IO) {
                    try {
                        handleClient(client, identity)
                    } finally {
                        activeSockets.remove(client)
                        clientSlots.release()
                    }
                }
            }
        }
        return ss.localPort
    }

    private suspend fun handleClient(client: Socket, identity: LocalSyncIdentity) {
        // Strict pre-auth cap and short timeout to block unauthenticated LAN OOM/slowloris DoS.
        client.soTimeout = HANDSHAKE_TIMEOUT_MS
        val link = TcpSyncLink(client, initialMaxFrameBytes = TcpSyncLink.MAX_HANDSHAKE_FRAME_BYTES)
        try {
            val channel = SyncHandshake.respond(
                link = link,
                localIdentity = identity,
                peerAuthorizer = { pub -> peerStore.isActivePublicKey(pub) },
            )
            // Peer is mutually authenticated; raise frame cap and timeout for sync session.
            link.maxFrameBytes = TcpSyncLink.MAX_FRAME_BYTES
            client.soTimeout = SESSION_TIMEOUT_MS
            try {
                val report = engine.syncSession(
                    channel = channel,
                    localNodeId = identity.nodeId,
                    isInitiator = false,
                    audioOffers = audioOffersProvider(),
                )
                peerStore.recordSync(
                    peerId = channel.remotePeer.peerId,
                    nowMs = System.currentTimeMillis(),
                    address = "${client.inetAddress.hostAddress}:${client.port}",
                )
                onSyncComplete(channel.remotePeer, report)
            } finally {
                channel.close()
            }
        } catch (t: Throwable) {
            onSyncError(t)
            runCatching { link.close() }
        }
    }

    fun stop() {
        running.set(false)
        runCatching { serverSocket?.close() }
        synchronized(activeSockets) {
            activeSockets.toList().forEach { runCatching { it.close() } }
            activeSockets.clear()
        }
        acceptJob?.cancel()
        serverSocket = null
        acceptJob = null
    }

    companion object {
        private const val MAX_CONCURRENT_CLIENTS = 8
        private const val HANDSHAKE_TIMEOUT_MS = 5_000
        private const val SESSION_TIMEOUT_MS = 30_000
    }
}

/**
 * Direct LAN TCP sync client supporting mDNS-discovered hosts or manual `host:port` override (#66).
 */
object TcpSyncClient {
    suspend fun syncWith(
        host: String,
        port: Int,
        peerStore: PairedPeerStore,
        engine: SyncEngine,
        expectedPeerPublicKey: ByteArray? = null,
        displayName: String = "Velum Device",
        audioOffers: List<ChunkedAudioProtocol.Message.Offer> = emptyList(),
        connectTimeoutMs: Int = 5_000,
    ): SyncMergeReport = withContext(Dispatchers.IO) {
        val identity = peerStore.getOrCreateIdentity(displayName)
        val socket = Socket()
        socket.connect(InetSocketAddress(host, port), connectTimeoutMs)
        socket.soTimeout = 30_000
        val link = TcpSyncLink(socket)
        val channel = SyncHandshake.initiate(
            link = link,
            localIdentity = identity,
            expectedPeerPublicKey = expectedPeerPublicKey,
            peerAuthorizer = { pub -> peerStore.isActivePublicKey(pub) },
        )
        try {
            val report = engine.syncSession(
                channel = channel,
                localNodeId = identity.nodeId,
                isInitiator = true,
                audioOffers = audioOffers,
            )
            peerStore.recordSync(
                peerId = channel.remotePeer.peerId,
                nowMs = System.currentTimeMillis(),
                address = "$host:$port",
            )
            report
        } finally {
            channel.close()
        }
    }
}
