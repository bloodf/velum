package dev.velum.ble.gatt

/**
 * Strict allow-list write guard for Pocket / OpenPocket (`APP&` command channel, #17).
 *
 * Only safe session-key, listing, battery/info, and stream/download commands are permitted.
 * Destructive or firmware commands (delete, format, erase, factory reset, OTA) and unknown
 * payloads are rejected before reaching the radio.
 */
object PocketWriteGuard : WriteGuard {
    private val ALLOWED_PREFIXES = listOf(
        "APP&SK&",
        "APP&LIST",
        "APP&U&",
        "APP&START",
        "APP&STOP",
        "APP&SYNC",
        "APP&BAT",
        "APP&INFO",
        "APP&TIME",
        "APP&WIFIO",
        "APP&WIFIC",
    )

    private val FORBIDDEN_TOKENS = listOf(
        "DEL",
        "FMT",
        "FORMAT",
        "ERASE",
        "WIPE",
        "RST",
        "RESET",
        "OTA",
        "UNBIND",
    )

    override fun check(plaintext: ByteArray) {
        require(plaintext.isNotEmpty()) { "Pocket write guard rejected empty command" }
        val text = plaintext.decodeToString().trimEnd('\u0000', '\r', '\n')
        require(text.startsWith("APP&")) { "Pocket write guard rejected non-APP& payload" }
        val upper = text.uppercase()
        require(FORBIDDEN_TOKENS.none { upper.contains(it) }) {
            "Pocket write guard blocked destructive/OTA command"
        }
        require(ALLOWED_PREFIXES.any { text.startsWith(it) }) {
            "Pocket write guard rejected unapproved command"
        }
    }
}
