package dev.velum.core.sync

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Public STUN-only ICE configuration (no Velum signaling or TURN server dependency by default, #67).
 * Users behind symmetric NAT / CGNAT may optionally configure their own TURN URL.
 */
@Serializable
data class WebRtcIceConfig(
    val stunServers: List<String> = DEFAULT_STUN_SERVERS,
    val userTurnServer: String? = null,
) {
    companion object {
        val DEFAULT_STUN_SERVERS = listOf(
            "stun:stun.l.google.com:19302",
            "stun:stun.cloudflare.com:3478",
        )
    }
}

/**
 * Serverless copy-paste / QR WebRTC signaling envelope (Offer or Answer, #67).
 */
@Serializable
data class WebRtcSignalEnvelope(
    val type: String, // "offer" or "answer"
    val peerId: String,
    val sdp: String,
    val iceCandidates: List<String> = emptyList(),
) {
    @OptIn(ExperimentalEncodingApi::class)
    fun encodeCompact(): String {
        val raw = json.encodeToString(this).encodeToByteArray()
        return "velum-rtc://v1/" + Base64.UrlSafe.encode(raw)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        @OptIn(ExperimentalEncodingApi::class)
        fun decodeCompact(encoded: String): WebRtcSignalEnvelope? {
            val trimmed = encoded.trim()
            if (!trimmed.startsWith("velum-rtc://v1/")) return null
            val b64 = trimmed.removePrefix("velum-rtc://v1/")
            return runCatching {
                val bytes = Base64.UrlSafe.decode(b64)
                json.decodeFromString<WebRtcSignalEnvelope>(bytes.decodeToString())
            }.getOrNull()
        }
    }
}

/**
 * Explicit NAT / ICE failure diagnostics surfaced to users when STUN-only hole punching cannot connect (#67).
 */
sealed class WebRtcNatError(val userMessage: String) : IllegalStateException(userMessage) {
    class SymmetricNatOrFirewall : WebRtcNatError(
        "Direct peer connection blocked by symmetric NAT or firewall (CGNAT). Use LAN sync, an encrypted .vlmb bundle, or a self-hosted TURN server.",
    )

    class IceTimeout : WebRtcNatError(
        "ICE connection timed out while traversing NAT. Verify both devices are online and try again or use LAN/bundle sync.",
    )

    class SignalingInvalid(detail: String) : WebRtcNatError("Invalid WebRTC offer/answer code: $detail")
}

/**
 * Raw datagram-style WebRTC DataChannel endpoint (SCTP max safe chunk = 16 KiB).
 */
interface RawWebRtcDataChannel {
    suspend fun sendPacket(packet: ByteArray)
    suspend fun receivePacket(): ByteArray?
    suspend fun close()
}

/**
 * [SyncTransportLink] layered over a [RawWebRtcDataChannel] with 16 KiB SCTP-safe chunking & reassembly (#67).
 * All sync frames remain end-to-end encrypted by [SyncHandshake] + [EncryptedSyncChannel] above this layer.
 */
class WebRtcDataChannelTransport(
    private val channel: RawWebRtcDataChannel,
) : SyncTransportLink {
    override suspend fun sendFrame(frame: ByteArray) {
        require(frame.size <= MAX_FRAME_BYTES) { "WebRTC frame exceeds limit" }
        val totalChunks = maxOf(1, (frame.size + CHUNK_PAYLOAD_BYTES - 1) / CHUNK_PAYLOAD_BYTES)
        for (i in 0 until totalChunks) {
            val start = i * CHUNK_PAYLOAD_BYTES
            val end = minOf(frame.size, start + CHUNK_PAYLOAD_BYTES)
            val chunkLen = end - start
            val packet = ByteArray(4 + chunkLen)
            packet[0] = ((i ushr 8) and 0xFF).toByte()
            packet[1] = (i and 0xFF).toByte()
            packet[2] = ((totalChunks ushr 8) and 0xFF).toByte()
            packet[3] = (totalChunks and 0xFF).toByte()
            frame.copyInto(packet, destinationOffset = 4, startIndex = start, endIndex = end)
            channel.sendPacket(packet)
        }
    }

    override suspend fun receiveFrame(): ByteArray? {
        var expectedIndex = 0
        var totalChunks = -1
        val assembled = ArrayList<Byte>()
        while (true) {
            val packet = channel.receivePacket() ?: return null
            if (packet.size < 4) throw SyncAuthException("Truncated WebRTC data channel packet")
            val index = ((packet[0].toInt() and 0xFF) shl 8) or (packet[1].toInt() and 0xFF)
            val total = ((packet[2].toInt() and 0xFF) shl 8) or (packet[3].toInt() and 0xFF)
            if (total <= 0 || index != expectedIndex) {
                throw SyncAuthException("Out-of-order WebRTC chunk ($index/$total, expected $expectedIndex)")
            }
            if (totalChunks == -1) totalChunks = total
            if (total != totalChunks) throw SyncAuthException("Inconsistent WebRTC chunk total")
            for (b in 4 until packet.size) assembled.add(packet[b])
            if (assembled.size > MAX_FRAME_BYTES) throw SyncAuthException("WebRTC frame exceeds limit")
            expectedIndex++
            if (expectedIndex == totalChunks) return ByteArray(assembled.size) { assembled[it] }
        }
    }

    override suspend fun close() = channel.close()

    companion object {
        const val CHUNK_PAYLOAD_BYTES = 16 * 1024 - 4
        const val MAX_FRAME_BYTES = 4 * 1024 * 1024
    }
}

/**
 * In-process paired WebRTC DataChannel transport for deterministic cross-network sync tests (#67).
 */
class LoopbackWebRtcDataChannelPair {
    private val aToB = Channel<ByteArray>(Channel.UNLIMITED)
    private val bToA = Channel<ByteArray>(Channel.UNLIMITED)

    val peerA: WebRtcDataChannelTransport = WebRtcDataChannelTransport(
        object : RawWebRtcDataChannel {
            override suspend fun sendPacket(packet: ByteArray) { aToB.send(packet) }
            override suspend fun receivePacket(): ByteArray? = bToA.receiveCatching().getOrNull()
            override suspend fun close() { aToB.close(); bToA.close() }
        },
    )

    val peerB: WebRtcDataChannelTransport = WebRtcDataChannelTransport(
        object : RawWebRtcDataChannel {
            override suspend fun sendPacket(packet: ByteArray) { bToA.send(packet) }
            override suspend fun receivePacket(): ByteArray? = aToB.receiveCatching().getOrNull()
            override suspend fun close() { aToB.close(); bToA.close() }
        },
    )
}
