package dev.velum.app.sync

import dev.velum.core.data.epochSecondsNow
import dev.velum.core.db.VelumDatabase
import dev.velum.core.security.SecureStore
import dev.velum.core.sync.HlcClock
import dev.velum.core.sync.PairedPeer
import dev.velum.core.sync.PairedPeerStore
import dev.velum.core.sync.PairingCoordinator
import dev.velum.core.sync.PairingTicket
import dev.velum.core.sync.SyncBundleBridge
import dev.velum.core.sync.SyncEngine
import dev.velum.core.sync.SyncMergeReport
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

sealed class P2pSyncStatus {
    data object Idle : P2pSyncStatus()
    data class Connecting(val peerName: String) : P2pSyncStatus()
    data class Synced(val peerName: String, val appliedEntities: Int, val atMs: Long) : P2pSyncStatus()
    data class Error(val message: String) : P2pSyncStatus()
}

data class P2pSyncUiState(
    val localNodeId: String = "",
    val localDisplayName: String = "Velum Device",
    val listeningPort: Int? = null,
    val peers: List<PairedPeer> = emptyList(),
    val activeTicket: PairingTicket? = null,
    val status: P2pSyncStatus = P2pSyncStatus.Idle,
)

/** True on platforms where direct LAN TCP P2P sync is implemented (Android, Desktop). */
expect fun isLanP2pSyncSupported(): Boolean

internal expect suspend fun syncPeerOverLan(
    host: String,
    port: Int,
    peerStore: PairedPeerStore,
    engine: SyncEngine,
    expectedPeerPublicKey: ByteArray?,
    displayName: String,
): SyncMergeReport

/**
 * Shared KMP coordinator for serverless P2P sync (#65–#72).
 * Manages local X25519 identity, pairing tickets, paired peer list, LAN sync, and offline encrypted `.vlmb` bundles.
 */
@OptIn(ExperimentalEncodingApi::class)
class P2pSyncCoordinator(
    private val db: VelumDatabase,
    secureStore: SecureStore,
    private val defaultDisplayName: String = "Velum Device",
    private val nowMs: () -> Long = { epochSecondsNow() * 1000L },
) {
    val peerStore = PairedPeerStore(secureStore)
    val pairing = PairingCoordinator(peerStore, nowMs)

    private val _state = MutableStateFlow(P2pSyncUiState(localDisplayName = defaultDisplayName))
    val state: StateFlow<P2pSyncUiState> = _state.asStateFlow()

    private var cachedEngine: SyncEngine? = null

    suspend fun engine(): SyncEngine {
        cachedEngine?.let { return it }
        val identity = peerStore.getOrCreateIdentity(defaultDisplayName)
        return SyncEngine(
            db = db,
            clock = HlcClock(node = identity.nodeId, now = nowMs),
            nowMs = nowMs,
        ).also { cachedEngine = it }
    }

    suspend fun refresh(listeningPort: Int? = _state.value.listeningPort) {
        val identity = peerStore.getOrCreateIdentity(defaultDisplayName)
        val peers = peerStore.listPeers()
        _state.update {
            it.copy(
                localNodeId = identity.nodeId,
                localDisplayName = identity.displayName,
                listeningPort = listeningPort,
                peers = peers,
            )
        }
    }

    suspend fun generatePairingTicket(host: String? = null, port: Int? = _state.value.listeningPort): PairingTicket {
        val ticket = pairing.createTicket(host = host, port = port, displayName = defaultDisplayName)
        _state.update { it.copy(activeTicket = ticket, status = P2pSyncStatus.Idle) }
        refresh(port)
        return ticket
    }

    suspend fun pairFromUri(uri: String): Result<PairedPeer> = runCatching {
        val peer = pairing.pairFromUri(uri)
        refresh()
        _state.update { it.copy(status = P2pSyncStatus.Idle) }
        peer
    }.onFailure { err ->
        _state.update { it.copy(status = P2pSyncStatus.Error(err.message ?: "Pairing failed")) }
    }

    suspend fun renamePeer(peerId: String, newName: String) {
        if (peerStore.renamePeer(peerId, newName)) refresh()
    }

    suspend fun revokePeer(peerId: String) {
        if (peerStore.revokePeer(peerId)) refresh()
    }

    suspend fun syncWithPeer(peerId: String, hostPortOverride: String? = null): Result<SyncMergeReport> {
        val peer = peerStore.listPeers().firstOrNull { it.peerId == peerId && !it.revoked }
            ?: return Result.failure(IllegalStateException("Peer not found or revoked"))
        val rawAddr = hostPortOverride?.trim()?.takeIf { it.isNotEmpty() } ?: peer.lastAddress
            ?: return Result.failure(IllegalStateException("Enter the peer's LAN address (host:port)"))
        val parts = rawAddr.split(':')
        val host = parts.getOrNull(0)?.trim().orEmpty()
        val port = parts.getOrNull(1)?.trim()?.toIntOrNull()
        if (host.isEmpty() || port == null || port !in 1..65535) {
            val msg = "Invalid address '$rawAddr' (expected host:port)"
            _state.update { it.copy(status = P2pSyncStatus.Error(msg)) }
            return Result.failure(IllegalArgumentException(msg))
        }
        _state.update { it.copy(status = P2pSyncStatus.Connecting(peer.displayName)) }
        return runCatching {
            val pub = Base64.decode(peer.publicKeyBase64)
            val report = syncPeerOverLan(
                host = host,
                port = port,
                peerStore = peerStore,
                engine = engine(),
                expectedPeerPublicKey = pub,
                displayName = defaultDisplayName,
            )
            refresh()
            _state.update {
                it.copy(status = P2pSyncStatus.Synced(peer.displayName, report.appliedEntities, nowMs()))
            }
            report
        }.onFailure { err ->
            _state.update { it.copy(status = P2pSyncStatus.Error(err.message ?: "LAN sync failed")) }
        }
    }

    suspend fun exportEncryptedBundle(passphrase: String): Result<ByteArray> = runCatching {
        SyncBundleBridge.exportSealedBundle(engine(), passphrase)
    }.onFailure { err ->
        _state.update { it.copy(status = P2pSyncStatus.Error(err.message ?: "Bundle export failed")) }
    }

    suspend fun importEncryptedBundle(passphrase: String, sealed: ByteArray): Result<SyncMergeReport> = runCatching {
        val report = SyncBundleBridge.importSealedBundle(engine(), passphrase, sealed)
        _state.update {
            it.copy(status = P2pSyncStatus.Synced("Encrypted bundle", report.appliedEntities, nowMs()))
        }
        report
    }.onFailure { err ->
        _state.update { it.copy(status = P2pSyncStatus.Error(err.message ?: "Bundle import failed")) }
    }
}
