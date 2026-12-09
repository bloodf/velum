package dev.velum.recorder.omi

/**
 * Pure-Kotlin ITU-T G.711 u-law to signed 16-bit little-endian PCM decoder, plus Omi button events (#15, #16).
 */
object OmiMuLawDecoder {
    fun decodeToPcm16Le(mulaw: ByteArray): ByteArray {
        val out = ByteArray(mulaw.size * 2)
        for (i in mulaw.indices) {
            val sample = decodeSample(mulaw[i].toInt() and 0xFF)
            out[i * 2] = (sample and 0xFF).toByte()
            out[i * 2 + 1] = ((sample ushr 8) and 0xFF).toByte()
        }
        return out
    }

    fun decodeSample(uVal: Int): Int {
        val inverted = uVal.inv() and 0xFF
        val sign = inverted and 0x80
        val exponent = (inverted ushr 4) and 0x07
        val mantissa = inverted and 0x0F
        var sample = ((mantissa shl 3) + 0x84) shl exponent
        sample -= 0x84
        return if (sign != 0) -sample else sample
    }
}

enum class OmiButtonEvent(val code: Int) {
    SingleTap(1),
    DoubleTap(2),
    LongPress(3),
    Press(4),
    Release(5),
    ;

    companion object {
        fun parse(bytes: ByteArray): OmiButtonEvent? {
            if (bytes.isEmpty()) return null
            val code = bytes[0].toInt() and 0xFF
            return entries.firstOrNull { it.code == code }
        }
    }
}
