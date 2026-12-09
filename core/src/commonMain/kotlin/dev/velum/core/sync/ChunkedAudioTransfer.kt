package dev.velum.core.sync

import kotlinx.serialization.Serializable

/**
 * Resumable, SHA-256 content-addressed chunked audio transfer protocol (#69).
 * Audio is transferred in 64 KiB chunks, deduplicated by content hash, and resumed from `offset` after disconnect.
 */
object ChunkedAudioProtocol {
    const val CHUNK_SIZE_BYTES = 64 * 1024
    const val MAX_AUDIO_BYTES = 512L * 1024 * 1024

    @Serializable
    sealed class Message {
        @Serializable
        data class Offer(val recordingId: String, val sha256Hex: String, val totalBytes: Long) : Message()

        @Serializable
        data class Have(val recordingId: String, val sha256Hex: String) : Message()

        @Serializable
        data class Want(val recordingId: String, val sha256Hex: String, val fromOffset: Long) : Message()

        @Serializable
        data class Chunk(val recordingId: String, val offset: Long, val dataBase64: String) : Message()

        @Serializable
        data class Done(val recordingId: String, val sha256Hex: String, val totalBytes: Long) : Message()
    }
}

/**
 * Pluggable local audio blob store for resumable chunked sync (implemented on disk or in memory for tests).
 */
interface SyncAudioBlobStore {
    fun hasBlob(sha256Hex: String): Boolean
    fun readChunk(sha256Hex: String, offset: Long, maxBytes: Int): ByteArray?
    fun partialOffset(sha256Hex: String): Long
    fun appendPartial(sha256Hex: String, offset: Long, bytes: ByteArray)
    /** Verifies final SHA-256 and atomically promotes partial to final blob. Returns true if valid. */
    fun commitPartial(sha256Hex: String, expectedTotalBytes: Long): Boolean
}

/**
 * In-memory [SyncAudioBlobStore] used by tests and lightweight sync coordinators.
 */
class InMemoryAudioBlobStore(
    private val sha256: (ByteArray) -> String,
) : SyncAudioBlobStore {
    private val committed = LinkedHashMap<String, ByteArray>()
    private val partials = LinkedHashMap<String, ArrayList<Byte>>()

    fun putCommitted(bytes: ByteArray): String {
        val hash = sha256(bytes)
        committed[hash] = bytes.copyOf()
        return hash
    }

    fun getCommitted(sha256Hex: String): ByteArray? = committed[sha256Hex]?.copyOf()

    override fun hasBlob(sha256Hex: String): Boolean = committed.containsKey(sha256Hex)

    override fun readChunk(sha256Hex: String, offset: Long, maxBytes: Int): ByteArray? {
        val data = committed[sha256Hex] ?: return null
        if (offset < 0 || offset >= data.size) return ByteArray(0)
        val end = minOf(data.size, (offset + maxBytes).toInt())
        return data.copyOfRange(offset.toInt(), end)
    }

    override fun partialOffset(sha256Hex: String): Long = partials[sha256Hex]?.size?.toLong() ?: 0L

    override fun appendPartial(sha256Hex: String, offset: Long, bytes: ByteArray) {
        val buf = partials.getOrPut(sha256Hex) { ArrayList() }
        require(offset == buf.size.toLong()) { "Non-contiguous chunk offset $offset (expected ${buf.size})" }
        for (b in bytes) buf.add(b)
    }

    override fun commitPartial(sha256Hex: String, expectedTotalBytes: Long): Boolean {
        val buf = partials[sha256Hex] ?: return false
        if (buf.size.toLong() != expectedTotalBytes) return false
        val bytes = ByteArray(buf.size) { buf[it] }
        if (sha256(bytes) != sha256Hex) {
            partials.remove(sha256Hex)
            return false
        }
        committed[sha256Hex] = bytes
        partials.remove(sha256Hex)
        return true
    }
}
