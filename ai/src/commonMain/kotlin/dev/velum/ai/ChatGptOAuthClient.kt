package dev.velum.ai

import dev.velum.core.data.epochSecondsNow
import dev.velum.core.integrations.ChatGptAuthorizationRequest
import dev.velum.core.integrations.ChatGptOAuth
import dev.velum.core.integrations.ChatGptOAuthSession
import dev.velum.core.integrations.ChatGptOAuthStore
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * HTTP client for Sign in with ChatGPT OAuth 2.0 token exchange, proactive refresh, and revocation.
 */
object ChatGptOAuthClient {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class TokenResponseDto(
        @SerialName("access_token") val accessToken: String = "",
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600L,
        val scope: String? = null,
        @SerialName("id_token") val idToken: String? = null,
        @SerialName("client_id") val clientId: String? = null,
    )

    suspend fun exchangeCode(
        httpClient: HttpClient,
        request: ChatGptAuthorizationRequest,
        code: String,
        issuedClientId: String? = null,
        nowEpochSeconds: () -> Long = ::epochSecondsNow,
    ): ChatGptOAuthSession {
        val effectiveClientId = issuedClientId?.takeIf { it.isNotBlank() } ?: request.clientId
        val response = httpClient.submitForm(
            url = ChatGptOAuth.TOKEN_ENDPOINT,
            formParameters = Parameters.build {
                append("grant_type", "authorization_code")
                append("client_id", effectiveClientId)
                append("code", code)
                append("code_verifier", request.codeVerifier)
                append("redirect_uri", request.redirectUri)
                append("resource", ChatGptOAuth.API_RESOURCE)
            },
        )
        if (!response.status.isSuccess()) {
            throw AiApiException(
                status = response.status.value,
                message = ApiErrorSanitizer.httpFailure("ChatGPT OAuth token exchange", response.status.value),
            )
        }
        val dto = json.decodeFromString<TokenResponseDto>(response.bodyAsText())
        require(dto.accessToken.isNotBlank()) { "ChatGPT OAuth response missing access_token" }
        val scopes = dto.scope.orEmpty().split(' ').filter { it.isNotBlank() }.toSet()
        if (scopes.isNotEmpty()) {
            require(ChatGptOAuth.REQUIRED_DIRECT_SCOPE in scopes) {
                "ChatGPT token missing required direct API scope (${ChatGptOAuth.REQUIRED_DIRECT_SCOPE})"
            }
        }
        val identity = ChatGptOAuth.parseIdTokenIdentity(dto.idToken)
        return ChatGptOAuthSession(
            accessToken = dto.accessToken,
            refreshToken = dto.refreshToken,
            expiresAtEpochSeconds = nowEpochSeconds() + dto.expiresIn.coerceAtLeast(60L),
            clientId = dto.clientId?.takeIf { it.isNotBlank() } ?: effectiveClientId,
            hostId = request.hostId,
            email = identity.email,
            displayName = identity.name,
        )
    }

    suspend fun refreshToken(
        httpClient: HttpClient,
        session: ChatGptOAuthSession,
        nowEpochSeconds: () -> Long = ::epochSecondsNow,
    ): ChatGptOAuthSession {
        val refresh = session.refreshToken?.takeIf { it.isNotBlank() }
            ?: throw MissingApiKeyException("ChatGPT session expired; please sign in again.")
        val response = httpClient.submitForm(
            url = ChatGptOAuth.TOKEN_ENDPOINT,
            formParameters = Parameters.build {
                append("grant_type", "refresh_token")
                append("client_id", session.clientId)
                append("refresh_token", refresh)
                append("resource", ChatGptOAuth.API_RESOURCE)
            },
        )
        if (!response.status.isSuccess()) {
            throw AiApiException(
                status = response.status.value,
                message = ApiErrorSanitizer.httpFailure("ChatGPT OAuth token refresh", response.status.value),
            )
        }
        val dto = json.decodeFromString<TokenResponseDto>(response.bodyAsText())
        require(dto.accessToken.isNotBlank()) { "ChatGPT OAuth refresh missing access_token" }
        val identity = ChatGptOAuth.parseIdTokenIdentity(dto.idToken)
        return session.copy(
            accessToken = dto.accessToken,
            refreshToken = dto.refreshToken?.takeIf { it.isNotBlank() } ?: session.refreshToken,
            expiresAtEpochSeconds = nowEpochSeconds() + dto.expiresIn.coerceAtLeast(60L),
            email = identity.email ?: session.email,
            displayName = identity.name ?: session.displayName,
        )
    }

    suspend fun revokeToken(
        httpClient: HttpClient,
        session: ChatGptOAuthSession,
    ) {
        val token = session.refreshToken?.takeIf { it.isNotBlank() }
            ?: session.accessToken.takeIf { it.isNotBlank() }
            ?: return
        runCatching {
            httpClient.submitForm(
                url = ChatGptOAuth.REVOKE_ENDPOINT,
                formParameters = Parameters.build {
                    append("token", token)
                    append("client_id", session.clientId)
                },
            )
        }
    }

    private val lifecycleMutex = Mutex()
    private var sessionGeneration: Long = 0L

    /** Invalidates any in-flight token refresh so sign-out or wipe can never be resurrected. */
    suspend fun invalidateSession() {
        lifecycleMutex.withLock {
            sessionGeneration += 1L
        }
    }

    /**
     * Returns a valid Bearer access token for ChatGPT OAuth, proactively refreshing 60s before expiry.
     * Serializes refreshes via [lifecycleMutex] and checks [sessionGeneration] so concurrent calls
     * never collide on a rotating refresh token and sign-out/wipe cannot be undone by an in-flight refresh.
     */
    suspend fun getValidAccessToken(
        httpClient: HttpClient,
        store: ChatGptOAuthStore,
        nowEpochSeconds: () -> Long = ::epochSecondsNow,
        forceRefresh: Boolean = false,
    ): String = lifecycleMutex.withLock {
        val genAtStart = sessionGeneration
        val session = store.load()
            ?: throw MissingApiKeyException("Sign in with ChatGPT in Settings → AI provider first.")
        if (!session.isSignedIn) {
            throw MissingApiKeyException("Sign in with ChatGPT in Settings → AI provider first.")
        }
        val now = nowEpochSeconds()
        val needsRefresh = forceRefresh ||
            session.accessToken.isBlank() ||
            now >= session.expiresAtEpochSeconds - 60L
        if (!needsRefresh) return@withLock session.accessToken
        val refreshed = refreshToken(httpClient, session, nowEpochSeconds)
        if (sessionGeneration != genAtStart) {
            throw MissingApiKeyException("ChatGPT session was signed out.")
        }
        store.save(refreshed)
        refreshed.accessToken
    }
}
