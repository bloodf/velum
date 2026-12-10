package dev.velum.core.sync

import dev.velum.core.bundle.secureRandomBytes
import dev.velum.core.security.SecureStore
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class PairedPeer(
    val peerId: String,
    val displayName: String,
    val publicKeyBase64: String,
    val pairedAtMs: Long,
    val revoked: Boolean = false,
    val lastAddress: String? = null,
    val lastSyncMs: Long? = null,
) {
    override fun toString(): String = "PairedPeer(peerId=$peerId, displayName=$displayName, revoked=$revoked)"
}

data class LocalSyncIdentity(
    val nodeId: String,
    val displayName: String,
    val privateKey: ByteArray,
    val publicKey: ByteArray,
) {
    @OptIn(ExperimentalEncodingApi::class)
    val publicKeyBase64: String get() = Base64.encode(publicKey)

    override fun toString(): String = "LocalSyncIdentity(nodeId=$nodeId, displayName=$displayName)"
}

@Serializable
private data class StoredLocalIdentity(
    val nodeId: String,
    val displayName: String,
    val privateKeyBase64: String,
)

/**
 * Persists this device's static X25519 identity and paired peer allow-list in [SecureStore] (#65, #68).
 * Never logs keys. Revoked peers stay recorded as `revoked = true` so replay/reconnect is rejected.
 */
@OptIn(ExperimentalEncodingApi::class)
class PairedPeerStore(
    private val store: SecureStore,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun getOrCreateIdentity(defaultDisplayName: String = "Velum Device"): LocalSyncIdentity {
        store.getString(KEY_LOCAL_IDENTITY)?.let { raw ->
            runCatching { json.decodeFromString<StoredLocalIdentity>(raw) }.getOrNull()?.let { stored ->
                val priv = Base64.decode(stored.privateKeyBase64)
                if (priv.size == X25519.KEY_BYTES) {
                    return LocalSyncIdentity(
                        nodeId = stored.nodeId,
                        displayName = stored.displayName,
                        privateKey = priv,
                        publicKey = X25519.publicKeyFromPrivate(priv),
                    )
                }
            }
        }
        val priv = X25519.generatePrivateKey()
        val pub = X25519.publicKeyFromPrivate(priv)
        val nodeId = "node-" + secureRandomBytes(8).joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        val stored = StoredLocalIdentity(
            nodeId = nodeId,
            displayName = defaultDisplayName,
            privateKeyBase64 = Base64.encode(priv),
        )
        store.putString(KEY_LOCAL_IDENTITY, json.encodeToString(stored))
        return LocalSyncIdentity(nodeId, defaultDisplayName, priv, pub)
    }

    suspend fun listPeers(): List<PairedPeer> {
        val raw = store.getString(KEY_PAIRED_PEERS) ?: return emptyList()
        return runCatching { json.decodeFromString<List<PairedPeer>>(raw) }.getOrDefault(emptyList())
    }

    suspend fun activePeers(): List<PairedPeer> = listPeers().filter { !it.revoked }

    suspend fun isActivePublicKey(publicKey: ByteArray): PairedPeer? {
        if (publicKey.size != X25519.KEY_BYTES) return null
        val target = Base64.encode(publicKey)
        if (target in retiredPublicKeys()) return null
        return listPeers().firstOrNull { !it.revoked && it.publicKeyBase64 == target }
    }

    suspend fun upsertPeer(peer: PairedPeer) {
        if (!peer.revoked) {
            require(peer.publicKeyBase64 !in retiredPublicKeys()) {
                "Cannot re-activate a revoked peer public key"
            }
        }
        val current = listPeers().filterNot { it.peerId == peer.peerId }
        savePeers(current + peer)
    }

    suspend fun renamePeer(peerId: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        val peers = listPeers()
        if (peers.none { it.peerId == peerId }) return false
        savePeers(peers.map { if (it.peerId == peerId) it.copy(displayName = trimmed) else it })
        return true
    }

    suspend fun revokePeer(peerId: String): Boolean {
        val peers = listPeers()
        val target = peers.firstOrNull { it.peerId == peerId } ?: return false
        val retired = retiredPublicKeys() + target.publicKeyBase64
        store.putString(KEY_RETIRED_KEYS, json.encodeToString(retired.toList()))
        savePeers(peers.map { if (it.peerId == peerId) it.copy(revoked = true) else it })
        return true
    }

    private suspend fun retiredPublicKeys(): Set<String> {
        val raw = store.getString(KEY_RETIRED_KEYS) ?: return emptySet()
        return runCatching { json.decodeFromString<List<String>>(raw).toSet() }.getOrDefault(emptySet())
    }

    suspend fun removePeer(peerId: String) {
        savePeers(listPeers().filterNot { it.peerId == peerId })
    }

    suspend fun recordSync(peerId: String, nowMs: Long, address: String? = null) {
        val peers = listPeers()
        if (peers.none { it.peerId == peerId }) return
        savePeers(
            peers.map {
                if (it.peerId == peerId) {
                    it.copy(lastSyncMs = nowMs, lastAddress = address ?: it.lastAddress)
                } else {
                    it
                }
            },
        )
    }

    private suspend fun savePeers(peers: List<PairedPeer>) {
        store.putString(KEY_PAIRED_PEERS, json.encodeToString(peers))
    }

    /** Removes local sync identity, paired peers, and retired keys during "Wipe all data". */
    suspend fun clearAll() {
        store.removeWithPrefix("sync.")
    }

    companion object {
        const val KEY_LOCAL_IDENTITY = "sync.local_identity_v1"
        const val KEY_PAIRED_PEERS = "sync.paired_peers_v1"
        const val KEY_RETIRED_KEYS = "sync.retired_keys_v1"
    }
}
