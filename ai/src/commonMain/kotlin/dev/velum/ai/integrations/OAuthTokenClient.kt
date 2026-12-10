package dev.velum.ai.integrations

import dev.velum.core.integrations.IntegrationConfig
import dev.velum.core.integrations.MultiProviderOAuthStore
import dev.velum.core.integrations.OAuthProvider
import dev.velum.core.integrations.OAuthTokenBundle
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Parameters
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

class OAuthReauthRequiredException(message: String) : IllegalStateException(message)

/**
 * On-device OAuth 2.0 + PKCE token exchange and automatic refresh client (#49, #50).
 * Never logs tokens or embeds raw token responses in exceptions.
 */
class OAuthTokenClient(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun exchangeCode(
        provider: OAuthProvider,
        clientId: String,
        redirectUri: String,
        code: String,
        codeVerifier: String,
        nowEpochSeconds: Long,
        tenant: String = IntegrationConfig.DEFAULT_MICROSOFT_TENANT,
    ): OAuthTokenBundle {
        val resp = http.post(provider.tokenEndpoint(tenant)) {
            setBody(
                FormDataContent(
                    Parameters.build {
                        append("grant_type", "authorization_code")
                        append("client_id", clientId)
                        append("redirect_uri", redirectUri)
                        append("code", code)
                        append("code_verifier", codeVerifier)
                    },
                ),
            )
        }
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            throw OAuthReauthRequiredException("${provider.id} OAuth token exchange failed (HTTP ${resp.status.value})")
        }
        return parseTokenResponse(body, nowEpochSeconds, fallbackRefresh = null)
    }

    suspend fun refreshToken(
        provider: OAuthProvider,
        clientId: String,
        refreshToken: String,
        nowEpochSeconds: Long,
        tenant: String = IntegrationConfig.DEFAULT_MICROSOFT_TENANT,
    ): OAuthTokenBundle {
        val resp = http.post(provider.tokenEndpoint(tenant)) {
            setBody(
                FormDataContent(
                    Parameters.build {
                        append("grant_type", "refresh_token")
                        append("client_id", clientId)
                        append("refresh_token", refreshToken)
                    },
                ),
            )
        }
        val body = resp.bodyAsText()
        if (!resp.status.isSuccess()) {
            if (resp.status.value == 400 || resp.status.value == 401) {
                throw OAuthReauthRequiredException("${provider.id} OAuth session expired (HTTP ${resp.status.value}); sign in again")
            }
            throw IllegalStateException("${provider.id} OAuth token refresh failed temporarily (HTTP ${resp.status.value})")
        }
        return parseTokenResponse(body, nowEpochSeconds, fallbackRefresh = refreshToken)
    }

    suspend fun validAccessToken(
        provider: OAuthProvider,
        clientId: String,
        store: MultiProviderOAuthStore,
        nowEpochSeconds: Long,
        tenant: String = IntegrationConfig.DEFAULT_MICROSOFT_TENANT,
    ): String {
        val current = store.loadTokens(provider)
            ?: throw OAuthReauthRequiredException("${provider.id} is not connected")
        val expiresAt = current.expiresAtEpochSeconds
        if (expiresAt == null || expiresAt - nowEpochSeconds > 60L) {
            return current.accessToken
        }
        val refresh = current.refreshToken?.takeIf { it.isNotBlank() }
            ?: throw OAuthReauthRequiredException("${provider.id} session expired; sign in again")
        val updated = refreshToken(provider, clientId, refresh, nowEpochSeconds, tenant)
        store.saveTokens(provider, updated)
        return updated.accessToken
    }

    private fun parseTokenResponse(
        body: String,
        nowEpochSeconds: Long,
        fallbackRefresh: String?,
    ): OAuthTokenBundle {
        val obj = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: throw OAuthReauthRequiredException("Invalid OAuth token response")
        val access = obj["access_token"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: throw OAuthReauthRequiredException("OAuth response missing access_token")
        val refresh = obj["refresh_token"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: fallbackRefresh
        val expiresIn = obj["expires_in"]?.jsonPrimitive?.longOrNull
        val scope = obj["scope"]?.jsonPrimitive?.content
        return OAuthTokenBundle(
            accessToken = access,
            refreshToken = refresh,
            expiresAtEpochSeconds = expiresIn?.let { nowEpochSeconds + it },
            scope = scope,
        )
    }
}
