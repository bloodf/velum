package dev.velum.recorder.soundcore

/**
 * Clean-room BLE constants and framing for Soundcore Work (Anker D3200) based on
 * documented MIT community protocol facts (#432). Hardware-unverified; community-tested.
 */
object SoundcoreUuids {
    const val SERVICE = "0000fe35-0000-1000-8000-00805f9b34fb"
    const val CMD_WRITE = "0000fe36-0000-1000-8000-00805f9b34fb"
    const val CMD_NOTIFY = "0000fe37-0000-1000-8000-00805f9b34fb"
    const val DATA_NOTIFY = "0000fe38-0000-1000-8000-00805f9b34fb"
    const val BATTERY_SERVICE = "0000180f-0000-1000-8000-00805f9b34fb"
    const val BATTERY_LEVEL = "00002a19-0000-1000-8000-00805f9b34fb"
}

object SoundcoreProtocol {
    val HEADER_MAGIC = byteArrayOf(0x08, 0xEE.toByte(), 0x00, 0x00, 0x00)

    // Safe read-only / sync commands (allow-listed in SoundcoreWriteGuard).
    const val CMD_GROUP_INFO: Int = 0x01
    const val CMD_ID_INFO: Int = 0x01
    const val CMD_ID_BATTERY: Int = 0x02

    const val CMD_GROUP_HANDSHAKE: Int = 0x2E
    const val CMD_ID_ECDH_INIT: Int = 0x01

    const val CMD_GROUP_FILE: Int = 0x1A
    const val CMD_ID_LIST_FILES: Int = 0x01
    const val CMD_ID_PULL_FILE: Int = 0x02
    const val CMD_ID_STOP_PULL: Int = 0x03

    // Explicitly forbidden destructive opcodes (blocked by SoundcoreWriteGuard).
    const val FORBIDDEN_DELETE_GROUP: Int = 0x1A
    const val FORBIDDEN_DELETE_ID: Int = 0x10
    const val FORBIDDEN_UNBIND_GROUP: Int = 0x87
    const val FORBIDDEN_FACTORY_WIPE_GROUP: Int = 0x01
    const val FORBIDDEN_FACTORY_WIPE_ID: Int = 0xB8
    const val FORBIDDEN_OTA_GROUP: Int = 0x05

    data class Frame(
        val group: Int,
        val commandId: Int,
        val payload: ByteArray,
    ) {
        override fun equals(other: Any?): Boolean =
            other is Frame && group == other.group && commandId == other.commandId && payload.contentEquals(other.payload)

        override fun hashCode(): Int = 31 * (31 * group + commandId) + payload.contentHashCode()
    }

    data class ListedFile(
        val sessionId: Long,
        val sizeBytes: Long,
        val durationSeconds: Int,
    )

    fun encodeFrame(group: Int, commandId: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val totalLen = HEADER_MAGIC.size + 4 + payload.size + 1
        val out = ByteArray(totalLen)
        HEADER_MAGIC.copyInto(out, 0)
        out[5] = (group and 0xFF).toByte()
        out[6] = (commandId and 0xFF).toByte()
        out[7] = (totalLen and 0xFF).toByte()
        out[8] = ((totalLen ushr 8) and 0xFF).toByte()
        if (payload.isNotEmpty()) payload.copyInto(out, 9)
        var sum = 0
        for (i in 0 until totalLen - 1) sum = (sum + (out[i].toInt() and 0xFF)) and 0xFF
        out[totalLen - 1] = sum.toByte()
        return out
    }

    fun decodeFrame(bytes: ByteArray): Frame? {
        if (bytes.size < 10) return null
        for (i in HEADER_MAGIC.indices) {
            if (bytes[i] != HEADER_MAGIC[i]) return null
        }
        val declaredLen = (bytes[7].toInt() and 0xFF) or ((bytes[8].toInt() and 0xFF) shl 8)
        if (declaredLen != bytes.size) return null
        var sum = 0
        for (i in 0 until bytes.size - 1) sum = (sum + (bytes[i].toInt() and 0xFF)) and 0xFF
        if ((bytes.last().toInt() and 0xFF) != sum) return null
        return Frame(
            group = bytes[5].toInt() and 0xFF,
            commandId = bytes[6].toInt() and 0xFF,
            payload = bytes.copyOfRange(9, bytes.size - 1),
        )
    }

    fun buildInfoRequest(): ByteArray = encodeFrame(CMD_GROUP_INFO, CMD_ID_INFO)
    fun buildBatteryRequest(): ByteArray = encodeFrame(CMD_GROUP_INFO, CMD_ID_BATTERY)
    fun buildListFilesRequest(): ByteArray = encodeFrame(CMD_GROUP_FILE, CMD_ID_LIST_FILES)

    fun buildPullFileRequest(sessionId: Long, offset: Long = 0L): ByteArray {
        val payload = ByteArray(12)
        for (i in 0 until 8) payload[i] = ((sessionId ushr (i * 8)) and 0xFFL).toByte()
        for (i in 0 until 4) payload[8 + i] = ((offset ushr (i * 8)) and 0xFFL).toByte()
        return encodeFrame(CMD_GROUP_FILE, CMD_ID_PULL_FILE, payload)
    }

    fun buildStopPullRequest(): ByteArray = encodeFrame(CMD_GROUP_FILE, CMD_ID_STOP_PULL)

    fun parseFileList(payload: ByteArray): List<ListedFile> {
        if (payload.isEmpty()) return emptyList()
        val count = payload[0].toInt() and 0xFF
        val result = ArrayList<ListedFile>(count)
        var pos = 1
        repeat(count) {
            if (pos + 16 > payload.size) return result
            var sessionId = 0L
            for (i in 0 until 8) sessionId = sessionId or ((payload[pos + i].toLong() and 0xFFL) shl (i * 8))
            var sizeBytes = 0L
            for (i in 0 until 4) sizeBytes = sizeBytes or ((payload[pos + 8 + i].toLong() and 0xFFL) shl (i * 8))
            var duration = 0
            for (i in 0 until 4) duration = duration or ((payload[pos + 12 + i].toInt() and 0xFF) shl (i * 8))
            result += ListedFile(sessionId = sessionId, sizeBytes = sizeBytes, durationSeconds = duration)
            pos += 16
        }
        return result
    }
}
