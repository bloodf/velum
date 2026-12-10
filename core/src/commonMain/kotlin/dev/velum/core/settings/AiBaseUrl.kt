package dev.velum.core.settings

/**
 * Validates OpenAI-compatible / Anthropic-compatible base URLs at settings and HTTP boundaries.
 *
 * HTTPS is required except for loopback (`localhost` / `127.0.0.1` / `::1` / `10.0.2.2`).
 * Rejects RFC 3986 userinfo (`@`), fragments (`#`), backslashes, whitespace/control chars,
 * cloud metadata endpoints, link-local ranges, unspecified addresses, and alternate-radix IPs.
 */
object AiBaseUrl {
    /** The Android emulator's alias for the host's loopback (allowed for cleartext in debug network_security_config). */
    const val EMULATOR_HOST = "10.0.2.2"

    private val metadataHosts = setOf(
        "169.254.169.254",
        "metadata.google.internal",
        "metadata.goog",
    )

    internal data class ParsedUrl(
        val scheme: String,
        val host: String,
        val normalized: String,
    )

    internal fun parseStrict(raw: String, label: String, trimTrailingSlash: Boolean): ParsedUrl {
        val normalized = raw.trim().let { if (trimTrailingSlash) it.trimEnd('/') else it }
        require(normalized.isNotEmpty()) { "$label must not be blank" }
        require(normalized.none { it.isWhitespace() || it.code < 0x20 || it == '\\' }) {
            "$label contains forbidden whitespace, control characters, or backslash"
        }
        require('#' !in normalized) { "$label must not contain a fragment (#)" }

        val schemeSep = normalized.indexOf("://")
        require(schemeSep > 0) { "$label must include a scheme (https://…)" }
        val scheme = normalized.substring(0, schemeSep).lowercase()
        val rest = normalized.substring(schemeSep + 3)
        val authority = rest.substringBefore('/').substringBefore('?')
        require(authority.isNotEmpty()) { "$label host must not be blank" }
        require('@' !in authority) { "$label must not contain userinfo (@)" }

        val rawHost = if (authority.startsWith('[')) {
            val close = authority.indexOf(']')
            require(close > 1) { "$label has malformed IPv6 literal" }
            val after = authority.substring(close + 1)
            require(after.isEmpty() || (after.startsWith(':') && after.substring(1).toIntOrNull() in 1..65535)) {
                "$label has invalid port"
            }
            authority.substring(1, close)
        } else {
            val colon = authority.indexOf(':')
            if (colon >= 0) {
                val portStr = authority.substring(colon + 1)
                require(portStr.toIntOrNull() in 1..65535) { "$label has invalid port" }
                authority.substring(0, colon)
            } else {
                authority
            }
        }

        val host = rawHost.lowercase().trimEnd('.')
        require(host.isNotEmpty()) { "$label host must not be blank" }
        require(host !in metadataHosts) {
            "$label host '$host' is blocked (cloud metadata)"
        }
        require(host != "0.0.0.0" && host != "::") {
            "$label host '$host' is blocked (unspecified address)"
        }
        require(!host.startsWith("169.254.") && !host.startsWith("fe80:")) {
            "$label host '$host' is blocked (link-local / metadata range)"
        }
        require(!isAlternateRadixIp(host)) {
            "$label host '$host' is blocked (non-canonical IP literal)"
        }
        return ParsedUrl(scheme = scheme, host = host, normalized = normalized)
    }

    /** Rejects pure integer IPs (`2852039166`), hex IPs (`0xa9fea9fe`), and octal/hex dotted octets (`0177.0.0.1`). */
    private fun isAlternateRadixIp(host: String): Boolean {
        if (host.all { it.isDigit() }) return true
        if (host.startsWith("0x") && host.length > 2 && host.drop(2).all { it.isDigit() || it in 'a'..'f' }) {
            return true
        }
        val parts = host.split('.')
        if (parts.size in 2..4 && parts.all { p -> p.isNotEmpty() && (p.all { it.isDigit() } || p.startsWith("0x")) }) {
            if (parts.size != 4) return true
            if (parts.any { p -> p.startsWith("0x") || (p.length > 1 && p.startsWith('0')) }) return true
        }
        return false
    }

    /** True for loopback endpoints (Ollama / LM Studio / local gateway) where an API key may be omitted. */
    fun isLoopback(raw: String): Boolean = runCatching {
        val parsed = parseStrict(raw, label = "API base URL", trimTrailingSlash = true)
        parsed.host == "localhost" ||
            parsed.host == "127.0.0.1" ||
            parsed.host == "::1" ||
            parsed.host == EMULATOR_HOST
    }.getOrDefault(false)

    internal fun isPrivateNetworkIp(host: String): Boolean {
        if (host.startsWith("fc") || host.startsWith("fd")) return host.contains(':')
        val parts = host.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull() ?: return false }
        if (octets.any { it !in 0..255 }) return false
        return when {
            octets[0] == 10 -> true
            octets[0] == 172 && octets[1] in 16..31 -> true
            octets[0] == 192 && octets[1] == 168 -> true
            else -> false
        }
    }

    fun normalizeAndValidate(url: String): String {
        val parsed = parseStrict(url, label = "Base URL", trimTrailingSlash = true)
        val loopback = parsed.host == "localhost" ||
            parsed.host == "127.0.0.1" ||
            parsed.host == "::1" ||
            parsed.host == EMULATOR_HOST
        when (parsed.scheme) {
            "https" -> Unit
            "http" -> require(loopback) {
                "HTTP base URLs are only allowed for localhost/127.0.0.1/::1/10.0.2.2 (got host=${parsed.host})"
            }
            else -> error("Base URL scheme must be https (or http for localhost), got '${parsed.scheme}'")
        }
        return parsed.normalized
    }
}
