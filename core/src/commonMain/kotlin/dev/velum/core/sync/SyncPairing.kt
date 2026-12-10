package dev.velum.core.sync

import dev.velum.core.bundle.secureRandomBytes
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * Single-use device pairing ticket encoded as QR URI (`velum-pair://v1?...`) and Beans-style 4-word passphrase (#65).
 */
data class PairingTicket(
    val nodeId: String,
    val displayName: String,
    val publicKeyBase64: String,
    val oneTimeTokenHex: String,
    val passphraseWords: String,
    val host: String?,
    val port: Int?,
    val expiresAtMs: Long,
) {
    fun toUri(): String = buildString {
        append("velum-pair://v1?")
        append("id=").append(encodeParam(nodeId))
        append("&name=").append(encodeParam(displayName))
        append("&pub=").append(encodeParam(publicKeyBase64))
        append("&tok=").append(oneTimeTokenHex)
        if (!host.isNullOrBlank()) append("&host=").append(encodeParam(host))
        if (port != null && port > 0) append("&port=").append(port)
        append("&exp=").append(expiresAtMs)
    }

    companion object {
        fun parseUri(raw: String): PairingTicket? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("velum-pair://v1?")) return null
            val params = trimmed.removePrefix("velum-pair://v1?")
                .split('&')
                .mapNotNull { part ->
                    val idx = part.indexOf('=')
                    if (idx <= 0) null else part.substring(0, idx) to decodeParam(part.substring(idx + 1))
                }.toMap()
            val id = params["id"]?.takeIf { it.isNotBlank() } ?: return null
            val name = params["name"]?.takeIf { it.isNotBlank() } ?: "Velum Device"
            val pub = params["pub"]?.takeIf { it.isNotBlank() } ?: return null
            val tok = params["tok"]?.takeIf { it.length >= 8 && it.length % 2 == 0 } ?: return null
            val exp = params["exp"]?.toLongOrNull() ?: return null
            val host = params["host"]?.takeIf { it.isNotBlank() }
            val port = params["port"]?.toIntOrNull()?.takeIf { it in 1..65535 }
            val tokBytes = runCatching { hexToBytes(tok) }.getOrNull() ?: return null
            val words = PairingWords.encode(tokBytes.copyOfRange(0, minOf(4, tokBytes.size)))
            return PairingTicket(
                nodeId = id,
                displayName = name,
                publicKeyBase64 = pub,
                oneTimeTokenHex = tok,
                passphraseWords = words,
                host = host,
                port = port,
                expiresAtMs = exp,
            )
        }

        private fun encodeParam(s: String): String = buildString {
            for (b in s.encodeToByteArray()) {
                val c = b.toInt() and 0xFF
                val safe = (c in 'a'.code..'z'.code) || (c in 'A'.code..'Z'.code) ||
                    (c in '0'.code..'9'.code) || c == '-'.code || c == '_'.code || c == '.'.code
                if (safe) append(c.toChar())
                else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
            }
        }

        private fun decodeParam(s: String): String {
            val out = ArrayList<Byte>(s.length)
            var i = 0
            while (i < s.length) {
                if (s[i] == '%' && i + 2 < s.length) {
                    val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                    if (v != null) {
                        out.add(v.toByte())
                        i += 3
                        continue
                    }
                }
                for (b in s[i].toString().encodeToByteArray()) out.add(b)
                i++
            }
            return out.toByteArray().decodeToString()
        }

        internal fun hexToBytes(hex: String): ByteArray = ByteArray(hex.length / 2) { i ->
            ((hex[2 * i].digitToInt(16) shl 4) or hex[2 * i + 1].digitToInt(16)).toByte()
        }
    }
}

/**
 * Beans-style human-typable 4-word pairing passphrase (256 distinct easy-to-read words = 32 bits / 4 bytes).
 */
object PairingWords {
    private val WORDS = arrayOf(
        "acorn", "amber", "anchor", "apple", "apron", "arch", "arrow", "aspen",
        "atlas", "audio", "autumn", "badge", "baker", "bamboo", "banjo", "basil",
        "beach", "beacon", "beaver", "berry", "birch", "bison", "blade", "bloom",
        "board", "boat", "breeze", "brick", "bridge", "brook", "brush", "cabin",
        "cable", "cactus", "camel", "canal", "candle", "cannon", "canyon", "cape",
        "cargo", "carpet", "carrot", "castle", "cedar", "cello", "chalk", "charm",
        "cherry", "chime", "cider", "citrus", "cliff", "clock", "cloud", "clover",
        "cobalt", "coffee", "comet", "compass", "copper", "coral", "cotton", "crane",
        "creek", "crest", "crown", "crystal", "daisy", "delta", "desert", "dolphin",
        "donkey", "dragon", "drift", "drum", "dune", "eagle", "earth", "echo",
        "elder", "elm", "ember", "emerald", "engine", "falcon", "feather", "fern",
        "ferry", "field", "fig", "finch", "fjord", "flame", "flint", "flora",
        "flute", "forest", "fossil", "fox", "frost", "garden", "garnet", "gecko",
        "geyser", "ginger", "glacier", "globe", "granite", "grape", "gravel", "grove",
        "harbor", "harp", "hawk", "hazel", "hearth", "helium", "heron", "hill",
        "hollow", "honey", "horizon", "ibis", "icicle", "indigo", "island", "ivory",
        "ivy", "jacket", "jade", "jaguar", "jasper", "juniper", "kayak", "kelp",
        "kettle", "kestrel", "kiwi", "koala", "lagoon", "lantern", "larch", "lark",
        "laurel", "lava", "lemon", "lemur", "lilac", "linden", "linen", "lion",
        "lizard", "lotus", "lunar", "lynx", "magnet", "magpie", "mango", "maple",
        "marble", "marsh", "meadow", "melon", "mercury", "mesa", "meteor", "mint",
        "mirror", "mist", "mocha", "monarch", "moose", "moss", "muffin", "mulberry",
        "nebula", "nectar", "nettle", "nickel", "nimbus", "nutmeg", "oak", "oasis",
        "obsidian", "ocean", "ochre", "olive", "onyx", "opal", "orange", "orchid",
        "oriole", "osprey", "otter", "owl", "oyster", "paddle", "palm", "panda",
        "panther", "papaya", "parrot", "peach", "pebble", "pelican", "pencil", "pepper",
        "perch", "petal", "pewter", "phoenix", "piano", "pine", "plover", "plum",
        "pocket", "polar", "poplar", "poppy", "prism", "puffin", "puma", "quartz",
        "quail", "quiver", "rabbit", "radish", "rain", "raven", "redwood", "reef",
        "ribbon", "ridge", "river", "robin", "rocket", "rowan", "ruby", "saffron",
        "sage", "salmon", "sandal", "sapphire", "saturn", "scarf", "schooner", "sequoia",
        "shadow", "shell", "silver", "slate", "spruce", "starling", "summit", "willow",
    )

    private val INDEX = WORDS.withIndex().associate { (i, w) -> w to i }

    fun encode(bytes: ByteArray): String =
        bytes.joinToString("-") { b -> WORDS[b.toInt() and 0xFF] }

    fun decode(phrase: String): ByteArray? {
        val parts = phrase.trim().lowercase().split('-', ' ', '\t').filter { it.isNotBlank() }
        if (parts.isEmpty()) return null
        val out = ByteArray(parts.size)
        for (i in parts.indices) {
            val idx = INDEX[parts[i]] ?: return null
            out[i] = idx.toByte()
        }
        return out
    }
}

/**
 * Manages single-use pairing tickets (TTL 5 min) and commits paired keys into [PairedPeerStore] (#65).
 */
@OptIn(ExperimentalEncodingApi::class)
class PairingCoordinator(
    private val peerStore: PairedPeerStore,
    private val nowMs: () -> Long,
    private val randomBytes: (Int) -> ByteArray = ::secureRandomBytes,
) {
    private var activeTicket: PairingTicket? = null
    private var activeTokenConsumed: Boolean = false

    suspend fun createTicket(
        host: String? = null,
        port: Int? = null,
        ttlMs: Long = 5 * 60 * 1000L,
        displayName: String = "Velum Device",
    ): PairingTicket {
        val identity = peerStore.getOrCreateIdentity(displayName)
        val tokenBytes = randomBytes(16)
        val tokenHex = tokenBytes.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        val words = PairingWords.encode(tokenBytes.copyOfRange(0, 4))
        val ticket = PairingTicket(
            nodeId = identity.nodeId,
            displayName = identity.displayName,
            publicKeyBase64 = identity.publicKeyBase64,
            oneTimeTokenHex = tokenHex,
            passphraseWords = words,
            host = host,
            port = port,
            expiresAtMs = nowMs() + ttlMs,
        )
        activeTicket = ticket
        activeTokenConsumed = false
        return ticket
    }

    /**
     * Validates an incoming pairing token (full hex or 4-word passphrase prefix) for the active single-use ticket.
     */
    fun consumeActiveToken(providedTokenOrWords: String): ByteArray? {
        val ticket = activeTicket ?: return null
        if (activeTokenConsumed || nowMs() > ticket.expiresAtMs) return null
        val trimmed = providedTokenOrWords.trim()
        val matched = if (trimmed.equals(ticket.oneTimeTokenHex, ignoreCase = true)) {
            true
        } else {
            val decodedWords = PairingWords.decode(trimmed)
            val expectedPrefix = PairingTicket.hexToBytes(ticket.oneTimeTokenHex).copyOfRange(0, 4)
            decodedWords != null && HkdfSha256.constantTimeEquals(decodedWords, expectedPrefix)
        }
        if (!matched) return null
        activeTokenConsumed = true
        return PairingTicket.hexToBytes(ticket.oneTimeTokenHex)
    }

    /**
     * Accepts a scanned QR URI (`velum-pair://v1?...`) from the remote device, validates expiry and key length,
     * and pins the remote peer into [PairedPeerStore].
     */
    suspend fun pairFromUri(uri: String): PairedPeer {
        val ticket = PairingTicket.parseUri(uri)
            ?: throw SyncAuthException("Invalid pairing QR code or URI")
        if (nowMs() > ticket.expiresAtMs) {
            throw SyncAuthException("Pairing ticket has expired; generate a fresh code")
        }
        val pub = runCatching { Base64.decode(ticket.publicKeyBase64) }.getOrNull()
            ?: throw SyncAuthException("Invalid peer public key encoding")
        if (pub.size != X25519.KEY_BYTES) {
            throw SyncAuthException("Peer public key must be 32 bytes")
        }
        val address = if (!ticket.host.isNullOrBlank() && ticket.port != null) "${ticket.host}:${ticket.port}" else null
        val peer = PairedPeer(
            peerId = ticket.nodeId,
            displayName = ticket.displayName,
            publicKeyBase64 = ticket.publicKeyBase64,
            pairedAtMs = nowMs(),
            revoked = false,
            lastAddress = address,
        )
        peerStore.upsertPeer(peer)
        return peer
    }
}
