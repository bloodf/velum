package dev.velum.core.integrations

import dev.velum.core.bundle.secureRandomBytes
import dev.velum.core.model.AiModelInfo
import dev.velum.core.security.SecureStore
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class ChatGptAuthorizationRequest(
    val authorizeUrl: String,
    val redirectUri: String,
    val state: String,
    val nonce: String,
    val codeVerifier: String,
    val hostId: String,
    val clientId: String,
) {
    override fun toString(): String =
        "ChatGptAuthorizationRequest(redirectUri=$redirectUri, clientId=$clientId, state=<redacted>, codeVerifier=<redacted>)"
}

data class ChatGptCallbackResult(
    val code: String,
    val issuedClientId: String? = null,
)

data class ChatGptIdentity(
    val email: String? = null,
    val name: String? = null,
)

@Serializable
data class ChatGptOAuthSession(
    val accessToken: String = "",
    val refreshToken: String? = null,
    val expiresAtEpochSeconds: Long = 0L,
    val clientId: String = ChatGptOAuth.DYNAMIC_CLIENT_ID,
    val hostId: String = "",
    val email: String? = null,
    val displayName: String? = null,
    val activeModel: String? = null,
) {
    val isSignedIn: Boolean get() = accessToken.isNotBlank() || !refreshToken.isNullOrBlank()

    override fun toString(): String =
        "ChatGptOAuthSession(signedIn=$isSignedIn, clientId=$clientId, activeModel=$activeModel, accessToken=<redacted>, refreshToken=<redacted>)"
}

/**
 * Sign in with ChatGPT OAuth 2.0 + OIDC + PKCE (S256) + Dynamic Client Registration.
 * Mirrors Vezuna's proven direct-token flow for OpenAI's Responses API (`chatgpt.tokens.use.direct`).
 */
object ChatGptOAuth {
    const val AUTHORIZE_ENDPOINT = "https://auth.openai.com/api/accounts/authorize"
    const val TOKEN_ENDPOINT = "https://auth.openai.com/api/accounts/oauth/token"
    const val REVOKE_ENDPOINT = "https://auth.openai.com/api/accounts/oauth/revoke"
    const val DYNAMIC_CLIENT_ID = "dynamic_agent_client"
    const val API_RESOURCE = "https://api.openai.com/v1"
    const val REQUIRED_DIRECT_SCOPE = "chatgpt.tokens.use.direct"
    const val SCOPES = "openid profile email offline_access resource.invoke chatgpt.tokens.use.direct"
    const val AGENT_NAME_HINT = "Velum"
    const val PROFILE_ID = "chatgpt_oauth"
    const val PROFILE_NAME = "ChatGPT"

    private val NON_CHAT_MARKERS = listOf(
        "whisper", "tts", "dall-e", "embedding", "moderation",
        "realtime", "audio", "transcribe", "sora", "babbage",
        "davinci", "computer-use", "image",
    )

    private val PREFERRED_MODELS = listOf(
        "gpt-5-mini",
        "gpt-5.4-mini",
        "gpt-5.2-mini",
        "gpt-5",
        "gpt-5.4",
        "gpt-4o-mini",
        "gpt-4o",
    )

    private val json = Json { ignoreUnknownKeys = true }

    fun createAuthorizationRequest(
        port: Int,
        existingClientId: String? = null,
        existingHostId: String? = null,
        randomBytes: (Int) -> ByteArray = ::secureRandomBytes,
    ): ChatGptAuthorizationRequest {
        require(port in 1..65535) { "Invalid loopback port: $port" }
        val redirectUri = "http://127.0.0.1:$port/callback"
        val verifier = OAuthPkceChallenge.base64UrlNoPad(randomBytes(48))
        val challenge = OAuthPkceChallenge.base64UrlNoPad(Sha256Core.digest(verifier.encodeToByteArray()))
        val state = OAuthPkceChallenge.base64UrlNoPad(randomBytes(36)).take(48)
        val nonce = OAuthPkceChallenge.base64UrlNoPad(randomBytes(36)).take(48)
        val hostId = existingHostId?.takeIf { it.isNotBlank() } ?: "urn:uuid:${randomUuidV4(randomBytes)}"
        val reusableClientId = existingClientId?.takeIf { it.isNotBlank() && it != DYNAMIC_CLIENT_ID }
        val clientId = reusableClientId ?: DYNAMIC_CLIENT_ID

        val authorizeUrl = buildString {
            append(AUTHORIZE_ENDPOINT)
            append("?response_type=code")
            append("&client_id=").append(OAuthAuthorizeUrl.urlEncode(clientId))
            append("&redirect_uri=").append(OAuthAuthorizeUrl.urlEncode(redirectUri))
            append("&scope=").append(OAuthAuthorizeUrl.urlEncode(SCOPES))
            append("&resource=").append(OAuthAuthorizeUrl.urlEncode(API_RESOURCE))
            append("&state=").append(OAuthAuthorizeUrl.urlEncode(state))
            append("&nonce=").append(OAuthAuthorizeUrl.urlEncode(nonce))
            append("&code_challenge=").append(OAuthAuthorizeUrl.urlEncode(challenge))
            append("&code_challenge_method=S256")
            append("&ext_agent_host_id=").append(OAuthAuthorizeUrl.urlEncode(hostId))
            if (reusableClientId == null) {
                append("&agent_name_hint=").append(OAuthAuthorizeUrl.urlEncode(AGENT_NAME_HINT))
            }
        }
        return ChatGptAuthorizationRequest(
            authorizeUrl = authorizeUrl,
            redirectUri = redirectUri,
            state = state,
            nonce = nonce,
            codeVerifier = verifier,
            hostId = hostId,
            clientId = clientId,
        )
    }

    fun parseCallback(query: String, expectedState: String): ChatGptCallbackResult {
        val params = parseQueryParams(query)
        val error = params["error"]
        if (!error.isNullOrBlank()) {
            val desc = params["error_description"]?.takeIf { it.isNotBlank() }
            throw IllegalStateException(if (desc != null) "ChatGPT sign-in failed: $error ($desc)" else "ChatGPT sign-in failed: $error")
        }
        val returnedState = params["state"]
        require(constantTimeEquals(returnedState, expectedState)) { "OAuth state mismatch" }
        val code = params["code"]?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException("OAuth callback missing authorization code")
        val issuedClientId = params["client_id"]?.takeIf { it.isNotBlank() }
        return ChatGptCallbackResult(code = code, issuedClientId = issuedClientId)
    }

    @OptIn(ExperimentalEncodingApi::class)
    fun parseIdTokenIdentity(idToken: String?): ChatGptIdentity {
        if (idToken.isNullOrBlank()) return ChatGptIdentity()
        val parts = idToken.split('.')
        if (parts.size < 2) return ChatGptIdentity()
        return runCatching {
            val payloadPadded = parts[1].padEnd((parts[1].length + 3) / 4 * 4, '=')
            val payloadJson = Base64.UrlSafe.decode(payloadPadded).decodeToString()
            val obj = json.parseToJsonElement(payloadJson).jsonObject
            ChatGptIdentity(
                email = obj["email"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() },
                name = obj["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() },
            )
        }.getOrDefault(ChatGptIdentity())
    }

    fun filterChatModels(models: List<AiModelInfo>): List<AiModelInfo> =
        models.filter { info ->
            val lower = info.id.lowercase()
            NON_CHAT_MARKERS.none { marker -> lower.contains(marker) }
        }

    fun pickPreferredModel(models: List<AiModelInfo>): String? {
        val chat = filterChatModels(models)
        if (chat.isEmpty()) return null
        val byId = chat.associateBy { it.id }
        for (preferred in PREFERRED_MODELS) {
            if (preferred in byId) return preferred
        }
        return chat.firstOrNull { it.id.startsWith("gpt-5") }?.id
            ?: chat.firstOrNull { it.id.startsWith("gpt-4") }?.id
            ?: chat.first().id
    }

    private fun constantTimeEquals(a: String?, b: String): Boolean {
        if (a.isNullOrEmpty()) return false
        val ab = a.encodeToByteArray()
        val bb = b.encodeToByteArray()
        if (ab.size != bb.size) return false
        var diff = 0
        for (i in ab.indices) diff = diff or (ab[i].toInt() xor bb[i].toInt())
        return diff == 0
    }

    private fun parseQueryParams(query: String): Map<String, String> {
        val clean = query.substringAfter('?').substringBefore('#')
        if (clean.isEmpty()) return emptyMap()
        return clean.split('&').mapNotNull { pair ->
            val eq = pair.indexOf('=')
            if (eq <= 0) null else pair.substring(0, eq) to urlDecode(pair.substring(eq + 1))
        }.toMap()
    }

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

    private fun randomUuidV4(randomBytes: (Int) -> ByteArray): String {
        val b = randomBytes(16)
        b[6] = ((b[6].toInt() and 0x0F) or 0x40).toByte()
        b[8] = ((b[8].toInt() and 0x3F) or 0x80).toByte()
        val hex = b.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
        return "${hex.substring(0, 8)}-${hex.substring(8, 12)}-${hex.substring(12, 16)}-${hex.substring(16, 20)}-${hex.substring(20, 32)}"
    }
}

/**
 * Encrypted local store for Sign in with ChatGPT OAuth sessions.
 * Retains `hostId` and dynamically-issued `clientId` on sign-out so subsequent sign-ins reuse them.
 */
class ChatGptOAuthStore(
    private val secureStore: SecureStore,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun load(): ChatGptOAuthSession? {
        val raw = secureStore.getString(KEY_SESSION)?.takeIf { it.isNotBlank() } ?: return null
        return runCatching { json.decodeFromString<ChatGptOAuthSession>(raw) }.getOrNull()
    }

    suspend fun save(session: ChatGptOAuthSession) {
        secureStore.putString(KEY_SESSION, json.encodeToString(session))
    }

    suspend fun signOut(): ChatGptOAuthSession? {
        val current = load() ?: return null
        val cleared = current.copy(
            accessToken = "",
            refreshToken = null,
            expiresAtEpochSeconds = 0L,
            email = null,
            displayName = null,
        )
        save(cleared)
        return current
    }

    suspend fun clearAll() {
        secureStore.remove(KEY_SESSION)
    }

    companion object {
        const val KEY_SESSION = "oauth.chatgpt.session_v1"
    }
}
