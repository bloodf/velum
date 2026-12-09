package dev.velum.core.sync

import dev.velum.core.bundle.secureRandomBytes
import dev.velum.core.integrations.WebhookCrypto

/**
 * Pure-Kotlin RFC 7748 X25519 (Curve25519 Diffie-Hellman) + RFC 5869 HKDF-SHA256 (#68).
 * Constant-time 16-limb Montgomery ladder over F_{2^255 - 19}, shared across Android, JVM, and iOS.
 */
object X25519 {
    const val KEY_BYTES = 32

    private val BASE_POINT = ByteArray(32).also { it[0] = 9 }
    private val A24 = longArrayOf(0xdb41, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)

    fun generatePrivateKey(randomBytes: (Int) -> ByteArray = ::secureRandomBytes): ByteArray {
        val k = randomBytes(KEY_BYTES)
        require(k.size == KEY_BYTES) { "Private key must be 32 bytes" }
        clamp(k)
        return k
    }

    fun publicKeyFromPrivate(privateKey: ByteArray): ByteArray =
        scalarMult(privateKey, BASE_POINT)

    /**
     * Computes X25519(privateKey, peerPublicKey) and rejects all-zero low-order outputs (RFC 7748 §6.1).
     */
    fun sharedSecret(privateKey: ByteArray, peerPublicKey: ByteArray): ByteArray {
        val out = scalarMult(privateKey, peerPublicKey)
        var acc = 0
        for (b in out) acc = acc or (b.toInt() and 0xFF)
        if (acc == 0) throw SyncAuthException("Invalid low-order X25519 peer public key")
        return out
    }

    internal fun scalarMult(scalar: ByteArray, point: ByteArray): ByteArray {
        require(scalar.size == KEY_BYTES) { "X25519 scalar must be 32 bytes" }
        require(point.size == KEY_BYTES) { "X25519 point must be 32 bytes" }
        val z = scalar.copyOf()
        clamp(z)

        val x = LongArray(16)
        unpack25519(x, point)
        val a = LongArray(16).also { it[0] = 1 }
        val b = x.copyOf()
        val c = LongArray(16)
        val d = LongArray(16).also { it[0] = 1 }
        val e = LongArray(16)
        val f = LongArray(16)

        for (i in 254 downTo 0) {
            val bit = (z[i ushr 3].toInt() ushr (i and 7)) and 1
            sel25519(a, b, bit)
            sel25519(c, d, bit)
            add(e, a, c)
            sub(a, a, c)
            add(c, b, d)
            sub(b, b, d)
            sq(d, e)
            sq(f, a)
            mul(a, c, a)
            mul(c, b, e)
            add(e, a, c)
            sub(a, a, c)
            sq(b, a)
            sub(c, d, f)
            mul(a, c, A24)
            add(a, a, d)
            mul(c, c, a)
            mul(a, d, f)
            mul(d, b, x)
            sq(b, e)
            sel25519(a, b, bit)
            sel25519(c, d, bit)
        }

        val inv = LongArray(16)
        inv25519(inv, c)
        val res = LongArray(16)
        mul(res, a, inv)
        val out = ByteArray(32)
        pack25519(out, res)
        return out
    }

    private fun clamp(k: ByteArray) {
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = (k[31].toInt() and 127).toByte()
        k[31] = (k[31].toInt() or 64).toByte()
    }

    private fun car25519(o: LongArray) {
        for (i in 0 until 16) {
            o[i] += 1L shl 16
            val c = o[i] shr 16
            if (i < 15) o[i + 1] += c - 1 else o[0] += 38 * (c - 1)
            o[i] -= c shl 16
        }
    }

    private fun sel25519(p: LongArray, q: LongArray, b: Int) {
        val c = -(b.toLong())
        for (i in 0 until 16) {
            val t = c and (p[i] xor q[i])
            p[i] = p[i] xor t
            q[i] = q[i] xor t
        }
    }

    private fun unpack25519(o: LongArray, n: ByteArray) {
        for (i in 0 until 16) {
            o[i] = ((n[2 * i].toInt() and 0xFF) + ((n[2 * i + 1].toInt() and 0xFF) shl 8)).toLong()
        }
        o[15] = o[15] and 0x7fffL
    }

    private fun pack25519(o: ByteArray, n: LongArray) {
        val m = LongArray(16)
        val t = n.copyOf()
        car25519(t)
        car25519(t)
        car25519(t)
        for (j in 0 until 2) {
            m[0] = t[0] - 0xffedL
            for (i in 1 until 15) {
                m[i] = t[i] - 0xffffL - ((m[i - 1] shr 16) and 1L)
                m[i - 1] = m[i - 1] and 0xffffL
            }
            m[15] = t[15] - 0x7fffL - ((m[14] shr 16) and 1L)
            val b = ((m[15] shr 16) and 1L).toInt()
            m[14] = m[14] and 0xffffL
            sel25519(t, m, 1 - b)
        }
        for (i in 0 until 16) {
            o[2 * i] = (t[i] and 0xFF).toByte()
            o[2 * i + 1] = ((t[i] shr 8) and 0xFF).toByte()
        }
    }

    private fun add(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] + b[i]
    }

    private fun sub(o: LongArray, a: LongArray, b: LongArray) {
        for (i in 0 until 16) o[i] = a[i] - b[i]
    }

    private fun mul(o: LongArray, a: LongArray, b: LongArray) {
        val t = LongArray(31)
        for (i in 0 until 16) {
            for (j in 0 until 16) {
                t[i + j] += a[i] * b[j]
            }
        }
        for (i in 0 until 15) t[i] += 38L * t[i + 16]
        for (i in 0 until 16) o[i] = t[i]
        car25519(o)
        car25519(o)
    }

    private fun sq(o: LongArray, a: LongArray) = mul(o, a, a)

    private fun inv25519(o: LongArray, i: LongArray) {
        val c = i.copyOf()
        for (a in 253 downTo 0) {
            sq(c, c)
            if (a != 2 && a != 4) mul(c, c, i)
        }
        c.copyInto(o)
    }
}

/**
 * RFC 5869 HKDF-SHA256 built on existing platform HMAC-SHA256 ([WebhookCrypto.hmacSha256Hex]).
 */
object HkdfSha256 {
    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray =
        hexToBytes(WebhookCrypto.hmacSha256Hex(key, data))

    fun extract(salt: ByteArray, ikm: ByteArray): ByteArray {
        val actualSalt = if (salt.isEmpty()) ByteArray(32) else salt
        return hmacSha256(actualSalt, ikm)
    }

    fun expand(prk: ByteArray, info: ByteArray, length: Int): ByteArray {
        require(length in 1..(255 * 32)) { "Invalid HKDF output length: $length" }
        val out = ByteArray(length)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < length) {
            t = hmacSha256(prk, t + info + byteArrayOf(counter.toByte()))
            val take = minOf(t.size, length - offset)
            t.copyInto(out, offset, 0, take)
            offset += take
            counter++
        }
        return out
    }

    fun deriveKey(salt: ByteArray, ikm: ByteArray, info: String, length: Int): ByteArray {
        val prk = extract(salt, ikm)
        return try {
            expand(prk, info.encodeToByteArray(), length)
        } finally {
            prk.fill(0)
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }

    private fun hexToBytes(hex: String): ByteArray {
        val out = ByteArray(hex.length / 2)
        for (i in out.indices) {
            val hi = hex[2 * i].digitToInt(16)
            val lo = hex[2 * i + 1].digitToInt(16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
