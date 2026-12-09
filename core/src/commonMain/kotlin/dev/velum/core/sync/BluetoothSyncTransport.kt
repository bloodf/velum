package dev.velum.core.sync

import kotlinx.coroutines.channels.Channel

/**
 * Low-MTU byte packet stream for offline Bluetooth (RFCOMM / BLE GATT) peer-to-peer fallback (#71).
 */
interface RawBluetoothPacketLink {
    suspend fun writePacket(packet: ByteArray)
    suspend fun readPacket(): ByteArray?
    suspend fun close()
}

/**
 * [SyncTransportLink] over MTU-fragmented Bluetooth packets (244-byte BLE/RFCOMM safe chunks, #71).
 * Carries the exact same [SyncHandshake] + [EncryptedSyncChannel] + [SyncEngine] E2EE protocol.
 */
class BluetoothSyncTransport(
    private val link: RawBluetoothPacketLink,
    private val mtuPayloadBytes: Int = DEFAULT_MTU_PAYLOAD,
) : SyncTransportLink {
    init {
        require(mtuPayloadBytes >= 16) { "Bluetooth MTU payload must be >= 16 bytes" }
    }

    override suspend fun sendFrame(frame: ByteArray) {
        val header = ByteArray(4)
        header[0] = ((frame.size ushr 24) and 0xFF).toByte()
        header[1] = ((frame.size ushr 16) and 0xFF).toByte()
        header[2] = ((frame.size ushr 8) and 0xFF).toByte()
        header[3] = (frame.size and 0xFF).toByte()
        val combined = header + frame
        var offset = 0
        while (offset < combined.size) {
            val end = minOf(combined.size, offset + mtuPayloadBytes)
            link.writePacket(combined.copyOfRange(offset, end))
            offset = end
        }
    }

    override suspend fun receiveFrame(): ByteArray? {
        val buf = ArrayList<Byte>()
        while (buf.size < 4) {
            val chunk = link.readPacket() ?: return null
            for (b in chunk) buf.add(b)
        }
        val frameLen = ((buf[0].toInt() and 0xFF) shl 24) or
            ((buf[1].toInt() and 0xFF) shl 16) or
            ((buf[2].toInt() and 0xFF) shl 8) or
            (buf[3].toInt() and 0xFF)
        if (frameLen < 0 || frameLen > MAX_FRAME_BYTES) {
            throw SyncAuthException("Invalid Bluetooth sync frame length: $frameLen")
        }
        while (buf.size < 4 + frameLen) {
            val chunk = link.readPacket() ?: throw SyncAuthException("Truncated Bluetooth sync stream")
            for (b in chunk) buf.add(b)
        }
        return ByteArray(frameLen) { buf[4 + it] }
    }

    override suspend fun close() = link.close()

    companion object {
        const val DEFAULT_MTU_PAYLOAD = 244
        const val MAX_FRAME_BYTES = 4 * 1024 * 1024
    }
}

/**
 * In-process paired Bluetooth MTU stream for offline fallback testing (#71).
 */
class LoopbackBluetoothSyncPair(mtuPayloadBytes: Int = BluetoothSyncTransport.DEFAULT_MTU_PAYLOAD) {
    private val aToB = Channel<ByteArray>(Channel.UNLIMITED)
    private val bToA = Channel<ByteArray>(Channel.UNLIMITED)

    val peerA: BluetoothSyncTransport = BluetoothSyncTransport(
        object : RawBluetoothPacketLink {
            override suspend fun writePacket(packet: ByteArray) { aToB.send(packet) }
            override suspend fun readPacket(): ByteArray? = bToA.receiveCatching().getOrNull()
            override suspend fun close() { aToB.close(); bToA.close() }
        },
        mtuPayloadBytes,
    )

    val peerB: BluetoothSyncTransport = BluetoothSyncTransport(
        object : RawBluetoothPacketLink {
            override suspend fun writePacket(packet: ByteArray) { bToA.send(packet) }
            override suspend fun readPacket(): ByteArray? = aToB.receiveCatching().getOrNull()
            override suspend fun close() { aToB.close(); bToA.close() }
        },
        mtuPayloadBytes,
    )
}
