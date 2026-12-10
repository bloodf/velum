package dev.velum.core.integrations

import dev.velum.core.bundle.secureRandomBytes
import dev.velum.core.security.SecureStore
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

enum class OAuthProvider(
    val id: String,
    val defaultScopes: List<String>,
) {
    Google(
        id = "google",
        defaultScopes = listOf(
            "https://www.googleapis.com/auth/calendar.readonly",
            "https://www.googleapis.com/auth/drive.file",
            "https://www.googleapis.com/auth/gmail.compose",
        ),
    ),
    Microsoft(
        id = "microsoft",
        defaultScopes = listOf(
            "Calendars.Read",
            "Notes.Create",
            "offline_access",
        ),
    );

    fun authEndpoint(tenant: String = IntegrationConfig.DEFAULT_MICROSOFT_TENANT): String = when (this) {
        Google -> "https://accounts.google.com/o/oauth2/v2/auth"
        Microsoft -> "https://login.microsoftonline.com/$tenant/oauth2/v2.0/authorize"
    }

    fun tokenEndpoint(tenant: String = IntegrationConfig.DEFAULT_MICROSOFT_TENANT): String = when (this) {
        Google -> "https://oauth2.googleapis.com/token"
        Microsoft -> "https://login.microsoftonline.com/$tenant/oauth2/v2.0/token"
    }
}

/**
 * RFC 7636 PKCE (S256) challenge generator and authorization URL builder (#49, #50).
 */
data class OAuthPkceChallenge(
    val codeVerifier: String,
    val codeChallenge: String,
    val state: String,
) {
    val codeChallengeMethod: String = "S256"

    /** Constant-time state comparison to mitigate OAuth login-CSRF. */
    fun verifyCallbackState(returnedState: String?): Boolean {
        if (returnedState.isNullOrEmpty()) return false
        val a = state.encodeToByteArray()
        val b = returnedState.encodeToByteArray()
        if (a.size != b.size) return false
        var diff = 0
        for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
        return diff == 0
    }

    /**
     * Validates an OAuth redirect callback URI against [expectedRedirectUri] and [state],
     * returning the authorization `code` only if both match and no `error` parameter is present.
     */
    fun parseAndVerifyCallbackCode(callbackUri: String, expectedRedirectUri: String): String? {
        val trimmed = callbackUri.trim()
        val expected = expectedRedirectUri.trim()
        if (expected.isEmpty() || trimmed.substringBefore('?').substringBefore('#') != expected) return null
        val query = trimmed.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        val params = query.split('&').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) null else pair.substring(0, eq) to urlDecode(pair.substring(eq + 1))
        }.toMap()
        if (!params["error"].isNullOrBlank()) return null
        if (!verifyCallbackState(params["state"])) return null
        return params["code"]?.takeIf { it.isNotBlank() }
    }

    override fun toString(): String =
        "OAuthPkceChallenge(codeChallenge=$codeChallenge, codeChallengeMethod=$codeChallengeMethod, codeVerifier=<redacted>, state=<redacted>)"

    companion object {
        @OptIn(ExperimentalEncodingApi::class)
        fun generate(randomBytes: (Int) -> ByteArray = ::secureRandomBytes): OAuthPkceChallenge {
            val verifier = base64UrlNoPad(randomBytes(48))
            val challenge = base64UrlNoPad(Sha256Core.digest(verifier.encodeToByteArray()))
            val state = base64UrlNoPad(randomBytes(24))
            return OAuthPkceChallenge(verifier, challenge, state)
        }

        @OptIn(ExperimentalEncodingApi::class)
        internal fun base64UrlNoPad(bytes: ByteArray): String =
            Base64.UrlSafe.encode(bytes).trimEnd('=')

        private fun urlDecode(s: String): String {
            val out = ArrayList<Byte>(s.length)
            var i = 0
            while (i < s.length) {
                when {
                    s[i] == '+' -> {
                        out.add(' '.code.toByte())
                        i++
                    }
                    s[i] == '%' && i + 2 < s.length -> {
                        val hi = s[i + 1].digitToIntOrNull(16)
                        val lo = s[i + 2].digitToIntOrNull(16)
                        if (hi != null && lo != null) {
                            out.add(((hi shl 4) or lo).toByte())
                            i += 3
                            continue
                        }
                        for (b in s[i].toString().encodeToByteArray()) out.add(b)
                        i++
                    }
                    else -> {
                        for (b in s[i].toString().encodeToByteArray()) out.add(b)
                        i++
                    }
                }
            }
            return out.toByteArray().decodeToString()
        }
    }
}

object OAuthAuthorizeUrl {
    fun build(
        provider: OAuthProvider,
        clientId: String,
        redirectUri: String,
        pkce: OAuthPkceChallenge,
        scopes: List<String> = provider.defaultScopes,
        tenant: String = IntegrationConfig.DEFAULT_MICROSOFT_TENANT,
    ): String {
        require(clientId.isNotBlank()) { "OAuth clientId required" }
        val base = provider.authEndpoint(tenant)
        return buildString {
            append(base)
            append("?client_id=").append(urlEncode(clientId.trim()))
            append("&redirect_uri=").append(urlEncode(redirectUri.trim()))
            append("&response_type=code")
            append("&scope=").append(urlEncode(scopes.joinToString(" ")))
            append("&code_challenge=").append(urlEncode(pkce.codeChallenge))
            append("&code_challenge_method=S256")
            append("&state=").append(urlEncode(pkce.state))
            if (provider == OAuthProvider.Google) {
                append("&access_type=offline&prompt=consent")
            }
        }
    }

    internal fun urlEncode(value: String): String = buildString(value.length) {
        for (b in value.encodeToByteArray()) {
            val c = b.toInt() and 0xFF
            val ch = c.toChar()
            if (ch.isLetterOrDigit() || ch == '-' || ch == '_' || ch == '.' || ch == '~') append(ch)
            else append('%').append(c.toString(16).uppercase().padStart(2, '0'))
        }
    }
}

/**
 * Multi-provider encrypted token + user-supplied client ID override store backed by [SecureStore] (#49, #50).
 * Never logs tokens.
 */
class MultiProviderOAuthStore(
    private val store: SecureStore,
) {
    private fun key(provider: OAuthProvider, field: String) = "oauth.${provider.id}.$field"

    suspend fun saveTokens(provider: OAuthProvider, bundle: OAuthTokenBundle) {
        store.putString(key(provider, "access_token"), bundle.accessToken)
        if (bundle.refreshToken.isNullOrBlank()) store.remove(key(provider, "refresh_token"))
        else store.putString(key(provider, "refresh_token"), bundle.refreshToken)
        if (bundle.expiresAtEpochSeconds == null) store.remove(key(provider, "expires_at"))
        else store.putString(key(provider, "expires_at"), bundle.expiresAtEpochSeconds.toString())
        if (bundle.scope.isNullOrBlank()) store.remove(key(provider, "scope"))
        else store.putString(key(provider, "scope"), bundle.scope)
    }

    suspend fun loadTokens(provider: OAuthProvider): OAuthTokenBundle? {
        val access = store.getString(key(provider, "access_token"))?.takeIf { it.isNotBlank() } ?: return null
        return OAuthTokenBundle(
            accessToken = access,
            refreshToken = store.getString(key(provider, "refresh_token")),
            expiresAtEpochSeconds = store.getString(key(provider, "expires_at"))?.toLongOrNull(),
            scope = store.getString(key(provider, "scope")),
        )
    }

    suspend fun clearTokens(provider: OAuthProvider) {
        listOf("access_token", "refresh_token", "expires_at", "scope").forEach {
            store.remove(key(provider, it))
        }
    }

    /** Clears all stored OAuth tokens and user-supplied client ID overrides across all providers. */
    suspend fun clearAll() {
        OAuthProvider.entries.forEach { provider ->
            clearTokens(provider)
            store.remove(key(provider, "client_id"))
        }
    }

    suspend fun saveUserClientIdOverride(provider: OAuthProvider, clientId: String?) {
        val trimmed = clientId?.trim().orEmpty()
        if (trimmed.isEmpty()) store.remove(key(provider, "client_id"))
        else store.putString(key(provider, "client_id"), trimmed)
    }

    suspend fun effectiveClientId(provider: OAuthProvider, config: IntegrationConfig): String? {
        val override = store.getString(key(provider, "client_id"))?.trim()?.takeIf { it.isNotEmpty() }
        if (override != null) return override
        return when (provider) {
            OAuthProvider.Google -> config.googleCalendarClientId
            OAuthProvider.Microsoft -> config.microsoftClientId
        }
    }

    suspend fun status(provider: OAuthProvider, config: IntegrationConfig): IntegrationAuthStatus {
        if (effectiveClientId(provider, config).isNullOrBlank()) return IntegrationAuthStatus.BlockedMissingClient
        return if (loadTokens(provider) != null) IntegrationAuthStatus.Connected else IntegrationAuthStatus.Disconnected
    }
}

/**
 * Compact pure-Kotlin RFC 6234 SHA-256 for PKCE S256 across all KMP targets (zero external deps).
 */
internal object Sha256Core {
    private val K = intArrayOf(
        0x428a2f98, 0x71374491, -0x4a3f0431, -0x164a245b, 0x3956c25b, 0x59f111f1, -0x6dc07d5c, -0x54e3a12b,
        -0x27f85568, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, -0x7f214e02, -0x6423f959, -0x3e640e8c,
        -0x1b64963f, -0x1041b87a, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
        -0x67c1aeae, -0x57ce3993, -0x4ffcd838, -0x40a68039, -0x391ff40d, -0x2a586eb9, 0x06ca6351, 0x14292967,
        0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, -0x7e3d36d2, -0x6d8dd37b,
        -0x5d40175f, -0x57e599b5, -0x3db47490, -0x3893ae5d, -0x2e6d17e7, -0x2966f9dc, -0x0bf1ca7b, 0x106aa070,
        0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, -0x7b3787ec, -0x7338fdf8, -0x6f410006, -0x5baf9315, -0x41065c09, -0x398e870e,
    )

    fun digest(input: ByteArray): ByteArray {
        val bitLen = input.size.toLong() * 8L
        val paddedLen = ((input.size + 9 + 63) / 64) * 64
        val msg = ByteArray(paddedLen)
        input.copyInto(msg)
        msg[input.size] = 0x80.toByte()
        for (i in 0 until 8) {
            msg[paddedLen - 1 - i] = ((bitLen ushr (8 * i)) and 0xFF).toByte()
        }

        var h0 = 0x6a09e667; var h1 = -0x4498517b; var h2 = 0x3c6ef372; var h3 = -0x5ab00ac6
        var h4 = 0x510e527f; var h5 = -0x64fa9774; var h6 = 0x1f83d9ab; var h7 = 0x5be0cd19
        val w = IntArray(64)

        var off = 0
        while (off < paddedLen) {
            for (i in 0 until 16) {
                val j = off + i * 4
                w[i] = ((msg[j].toInt() and 0xFF) shl 24) or
                    ((msg[j + 1].toInt() and 0xFF) shl 16) or
                    ((msg[j + 2].toInt() and 0xFF) shl 8) or
                    (msg[j + 3].toInt() and 0xFF)
            }
            for (i in 16 until 64) {
                val s0 = w[i - 15].rotateRight(7) xor w[i - 15].rotateRight(18) xor (w[i - 15] ushr 3)
                val s1 = w[i - 2].rotateRight(17) xor w[i - 2].rotateRight(19) xor (w[i - 2] ushr 10)
                w[i] = w[i - 16] + s0 + w[i - 7] + s1
            }
            var a = h0; var b = h1; var c = h2; var d = h3
            var e = h4; var f = h5; var g = h6; var h = h7
            for (i in 0 until 64) {
                val s1 = e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)
                val ch = (e and f) xor (e.inv() and g)
                val t1 = h + s1 + ch + K[i] + w[i]
                val s0 = a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)
                val maj = (a and b) xor (a and c) xor (b and c)
                val t2 = s0 + maj
                h = g; g = f; f = e; e = d + t1; d = c; c = b; b = a; a = t1 + t2
            }
            h0 += a; h1 += b; h2 += c; h3 += d; h4 += e; h5 += f; h6 += g; h7 += h
            off += 64
        }

        val out = ByteArray(32)
        val hs = intArrayOf(h0, h1, h2, h3, h4, h5, h6, h7)
        for (i in hs.indices) {
            out[i * 4] = (hs[i] ushr 24).toByte()
            out[i * 4 + 1] = (hs[i] ushr 16).toByte()
            out[i * 4 + 2] = (hs[i] ushr 8).toByte()
            out[i * 4 + 3] = hs[i].toByte()
        }
        return out
    }
}
