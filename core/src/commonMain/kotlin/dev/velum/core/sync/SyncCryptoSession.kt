package dev.velum.core.sync

import dev.velum.core.bundle.secureRandomBytes
import dev.velum.protocol.ChaCha20Poly1305
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

class SyncAuthException(message: String) : IllegalStateException(message)

/**
 * Framing transport abstraction shared by LAN TCP (#66), WebRTC DataChannel (#67), and Bluetooth (#71).
 */
interface SyncTransportLink {
    suspend fun sendFrame(frame: ByteArray)
    suspend fun receiveFrame(): ByteArray?
    suspend fun close()
}

/**
 * Mutually authenticated, forward-secret 3-message Noise-style handshake over X25519 + HKDF-SHA256 (#68).
 *
 * - Both peers prove possession of their static X25519 private key AND fresh ephemeral key.
 * - Unpaired or revoked peers are rejected before completing the handshake.
 * - All post-handshake messages use directional ChaCha20-Poly1305 keys with monotonic 64-bit counter nonces.
 */
object SyncHandshake {
    private const val PROTOCOL_VERSION: Byte = 1
    private val HANDSHAKE_SALT = "velum-p2p-handshake-v1".encodeToByteArray()

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun initiate(
        link: SyncTransportLink,
        localIdentity: LocalSyncIdentity,
        expectedPeerPublicKey: ByteArray? = null,
        peerAuthorizer: suspend (ByteArray) -> PairedPeer?,
        pairingToken: ByteArray? = null,
        randomBytes: (Int) -> ByteArray = ::secureRandomBytes,
    ): EncryptedSyncChannel {
        val ePriv = X25519.generatePrivateKey(randomBytes)
        val ePub = X25519.publicKeyFromPrivate(ePriv)
        val nonce = randomBytes(16)
        val msg1 = byteArrayOf(PROTOCOL_VERSION) + localIdentity.publicKey + ePub + nonce
        try {
            link.sendFrame(msg1)
            val msg2 = link.receiveFrame() ?: throw SyncAuthException("Peer closed during handshake")
            if (msg2.size != 96) throw SyncAuthException("Malformed handshake response")

            val respStaticPub = msg2.copyOfRange(0, 32)
            val respEphPub = msg2.copyOfRange(32, 64)
            val respAuthTag = msg2.copyOfRange(64, 96)

            if (expectedPeerPublicKey != null && !HkdfSha256.constantTimeEquals(respStaticPub, expectedPeerPublicKey)) {
                throw SyncAuthException("Peer static key does not match expected paired device")
            }
            val peer = peerAuthorizer(respStaticPub)
                ?: throw SyncAuthException("Unpaired or revoked peer")

            val keys = deriveKeys(
                isInitiator = true,
                staticPriv = localIdentity.privateKey,
                ephPriv = ePriv,
                peerStaticPub = respStaticPub,
                peerEphPub = respEphPub,
                transcript = msg1 + respStaticPub + respEphPub,
                pairingToken = pairingToken,
            )
            if (!HkdfSha256.constantTimeEquals(respAuthTag, keys.confirmResponder)) {
                keys.zeroAll()
                throw SyncAuthException("Handshake authentication tag mismatch")
            }

            link.sendFrame(keys.confirmInitiator)
            return EncryptedSyncChannel(
                link = link,
                remotePeer = peer,
                remotePublicKeyBase64 = Base64.encode(respStaticPub),
                sendKey = keys.initToResp,
                recvKey = keys.respToInit,
            )
        } catch (t: Throwable) {
            runCatching { link.close() }
            throw t
        } finally {
            ePriv.fill(0)
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun respond(
        link: SyncTransportLink,
        localIdentity: LocalSyncIdentity,
        peerAuthorizer: suspend (ByteArray) -> PairedPeer?,
        pairingToken: ByteArray? = null,
        randomBytes: (Int) -> ByteArray = ::secureRandomBytes,
    ): EncryptedSyncChannel {
        val ePriv = X25519.generatePrivateKey(randomBytes)
        val ePub = X25519.publicKeyFromPrivate(ePriv)
        try {
            val msg1 = link.receiveFrame() ?: throw SyncAuthException("Peer closed before handshake")
            if (msg1.size != 81 || msg1[0] != PROTOCOL_VERSION) {
                throw SyncAuthException("Unsupported handshake protocol or malformed message")
            }
            val initStaticPub = msg1.copyOfRange(1, 33)
            val initEphPub = msg1.copyOfRange(33, 65)

            val peer = peerAuthorizer(initStaticPub)
                ?: throw SyncAuthException("Unpaired or revoked peer")

            val keys = deriveKeys(
                isInitiator = false,
                staticPriv = localIdentity.privateKey,
                ephPriv = ePriv,
                peerStaticPub = initStaticPub,
                peerEphPub = initEphPub,
                transcript = msg1 + localIdentity.publicKey + ePub,
                pairingToken = pairingToken,
            )
            val msg2 = localIdentity.publicKey + ePub + keys.confirmResponder
            link.sendFrame(msg2)

            val msg3 = link.receiveFrame() ?: run {
                keys.zeroAll()
                throw SyncAuthException("Peer closed before confirmation")
            }
            if (msg3.size != 32 || !HkdfSha256.constantTimeEquals(msg3, keys.confirmInitiator)) {
                keys.zeroAll()
                throw SyncAuthException("Initiator confirmation tag mismatch")
            }

            return EncryptedSyncChannel(
                link = link,
                remotePeer = peer,
                remotePublicKeyBase64 = Base64.encode(initStaticPub),
                sendKey = keys.respToInit,
                recvKey = keys.initToResp,
            )
        } catch (t: Throwable) {
            runCatching { link.close() }
            throw t
        } finally {
            ePriv.fill(0)
        }
    }

    private data class DerivedKeys(
        val initToResp: ByteArray,
        val respToInit: ByteArray,
        val confirmInitiator: ByteArray,
        val confirmResponder: ByteArray,
    ) {
        fun zeroAll() {
            initToResp.fill(0)
            respToInit.fill(0)
            confirmInitiator.fill(0)
            confirmResponder.fill(0)
        }
    }

    private fun deriveKeys(
        isInitiator: Boolean,
        staticPriv: ByteArray,
        ephPriv: ByteArray,
        peerStaticPub: ByteArray,
        peerEphPub: ByteArray,
        transcript: ByteArray,
        pairingToken: ByteArray?,
    ): DerivedKeys {
        val ee = X25519.sharedSecret(ephPriv, peerEphPub)
        val es = if (isInitiator) X25519.sharedSecret(ephPriv, peerStaticPub) else X25519.sharedSecret(staticPriv, peerEphPub)
        val se = if (isInitiator) X25519.sharedSecret(staticPriv, peerEphPub) else X25519.sharedSecret(ephPriv, peerStaticPub)
        val ss = X25519.sharedSecret(staticPriv, peerStaticPub)
        val ikm = ee + es + se + ss + (pairingToken ?: ByteArray(0))
        val prk = HkdfSha256.extract(HANDSHAKE_SALT + transcript, ikm)
        try {
            val block = HkdfSha256.expand(prk, "velum-p2p-session-keys-v1".encodeToByteArray(), 128)
            return DerivedKeys(
                initToResp = block.copyOfRange(0, 32),
                respToInit = block.copyOfRange(32, 64),
                confirmInitiator = block.copyOfRange(64, 96),
                confirmResponder = block.copyOfRange(96, 128),
            )
        } finally {
            ee.fill(0); es.fill(0); se.fill(0); ss.fill(0); ikm.fill(0); prk.fill(0)
        }
    }
}

/**
 * Post-handshake encrypted channel using RFC 8439 ChaCha20-Poly1305 with monotonic 64-bit counter nonces.
 */
class EncryptedSyncChannel internal constructor(
    private val link: SyncTransportLink,
    val remotePeer: PairedPeer,
    val remotePublicKeyBase64: String,
    private val sendKey: ByteArray,
    private val recvKey: ByteArray,
) {
    private var sendSeq: Long = 0L
    private var recvSeq: Long = 0L
    private var closed: Boolean = false

    suspend fun send(plaintext: ByteArray) {
        check(!closed) { "Sync channel closed" }
        val seq = sendSeq++
        val nonce = counterNonce(seq)
        val aad = u64Le(seq)
        val sealed = ChaCha20Poly1305.seal(sendKey, nonce, aad, plaintext)
        link.sendFrame(aad + sealed)
    }

    suspend fun receive(): ByteArray? {
        check(!closed) { "Sync channel closed" }
        val frame = link.receiveFrame() ?: return null
        if (frame.size < 8 + ChaCha20Poly1305.TAG_BYTES) {
            throw SyncAuthException("Truncated encrypted sync frame")
        }
        val expectedSeq = recvSeq
        val wireSeq = readU64Le(frame, 0)
        if (wireSeq != expectedSeq) {
            throw SyncAuthException("Out-of-order or replayed sync frame (expected $expectedSeq, got $wireSeq)")
        }
        val aad = frame.copyOfRange(0, 8)
        val nonce = counterNonce(expectedSeq)
        val plain = ChaCha20Poly1305.open(recvKey, nonce, aad, frame, 8, frame.size - 8)
            ?: throw SyncAuthException("Sync frame authentication failed")
        recvSeq = expectedSeq + 1
        return plain
    }

    suspend fun close() {
        if (!closed) {
            closed = true
            sendKey.fill(0)
            recvKey.fill(0)
            runCatching { link.close() }
        }
    }

    private fun counterNonce(seq: Long): ByteArray = ByteArray(12).also { out ->
        val le = u64Le(seq)
        le.copyInto(out, destinationOffset = 4)
    }

    private fun u64Le(v: Long): ByteArray = ByteArray(8) { i -> ((v ushr (8 * i)) and 0xFF).toByte() }

    private fun readU64Le(src: ByteArray, offset: Int): Long {
        var out = 0L
        for (i in 0 until 8) {
            out = out or ((src[offset + i].toLong() and 0xFFL) shl (8 * i))
        }
        return out
    }
}
