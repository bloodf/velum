package dev.velum.app.sync

import dev.velum.core.sync.MacosMdnsAdvertiser
import dev.velum.core.sync.PairedPeerStore
import dev.velum.core.sync.SyncEngine
import dev.velum.core.sync.SyncMergeReport
import dev.velum.core.sync.TcpSyncClient
import dev.velum.core.sync.TcpSyncServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

actual fun isLanP2pSyncSupported(): Boolean = true

internal actual suspend fun syncPeerOverLan(
    host: String,
    port: Int,
    peerStore: PairedPeerStore,
    engine: SyncEngine,
    expectedPeerPublicKey: ByteArray?,
    displayName: String,
): SyncMergeReport = TcpSyncClient.syncWith(
    host = host,
    port = port,
    peerStore = peerStore,
    engine = engine,
    expectedPeerPublicKey = expectedPeerPublicKey,
    displayName = displayName,
)

/**
 * Desktop background sync daemon (#66, #70): listens on a local TCP port, advertises `_velum-sync._tcp.`
 * via macOS mDNS when available, and shuts down cleanly on app exit.
 */
class DesktopSyncDaemon(
    private val coordinator: P2pSyncCoordinator,
    private val port: Int = 0,
) {
    private var server: TcpSyncServer? = null
    private val mdns = MacosMdnsAdvertiser()

    val boundPort: Int get() = server?.boundPort ?: -1

    fun start(scope: CoroutineScope) {
        if (server != null) return
        scope.launch {
            val engine = coordinator.engine()
            val identity = coordinator.peerStore.getOrCreateIdentity("Velum Desktop")
            val tcp = TcpSyncServer(
                peerStore = coordinator.peerStore,
                engine = engine,
                displayName = identity.displayName,
                port = port,
                onSyncComplete = { _, _ -> scope.launch { coordinator.refresh(boundPort) } },
            )
            val actualPort = tcp.start(scope)
            server = tcp
            mdns.start(identity.nodeId, actualPort)
            coordinator.refresh(actualPort)
        }
    }

    fun stop() {
        mdns.stop()
        server?.stop()
        server = null
    }
}
