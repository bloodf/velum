package dev.velum.app.sync

import dev.velum.core.sync.PairedPeerStore
import dev.velum.core.sync.SyncEngine
import dev.velum.core.sync.SyncMergeReport

internal actual suspend fun syncPeerOverLan(
    host: String,
    port: Int,
    peerStore: PairedPeerStore,
    engine: SyncEngine,
    expectedPeerPublicKey: ByteArray?,
    displayName: String,
): SyncMergeReport = throw UnsupportedOperationException(
    "Direct LAN TCP sync on iOS uses encrypted .vlmb bundle or WebRTC transport.",
)
