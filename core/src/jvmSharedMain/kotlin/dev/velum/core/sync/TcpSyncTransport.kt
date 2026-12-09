package dev.velum.core.sync

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Length-prefixed TCP [SyncTransportLink] shared across Android and Desktop (`jvmSharedMain`, #66).
 * Every frame is `u32Be length || payload`, capped at [MAX_FRAME_BYTES] (4 MiB).
 */
class TcpSyncLink(
    private val socket: Socket,
) : SyncTransportLink {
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
        if (len < 0 || len > MAX_FRAME_BYTES) {
            throw SyncAuthException("Invalid sync frame length: $len")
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
                launch(Dispatchers.IO) {
                    handleClient(client, identity)
                }
            }
        }
        return ss.localPort
    }

    private suspend fun handleClient(client: Socket, identity: LocalSyncIdentity) {
        client.soTimeout = 30_000
        val link = TcpSyncLink(client)
        try {
            val channel = SyncHandshake.respond(
                link = link,
                localIdentity = identity,
                peerAuthorizer = { pub -> peerStore.isActivePublicKey(pub) },
            )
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
        acceptJob?.cancel()
        serverSocket = null
        acceptJob = null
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
