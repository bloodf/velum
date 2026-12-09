package dev.velum.cloud.store

import dev.velum.core.cloud.CloudAccountContract
import dev.velum.core.cloud.CloudSession
import dev.velum.core.security.SecureStore
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Store-only account client: Sign in with Google / Apple ID token exchange + self-service deletion (#78, #83).
 * Never compiled into `oss` builds.
 */
class StoreAccountClient(
    private val config: StoreCloudConfig,
    private val http: HttpClient,
    private val store: SecureStore,
) : CloudAccountContract {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun signInWithIdToken(provider: String, idToken: String): CloudSession {
        require(provider in setOf("google", "apple")) { "Unsupported sign-in provider: $provider" }
        require(idToken.isNotBlank()) { "ID token required" }
        val resp = http.post("${config.baseUrl}/v1/auth/signin") {
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("provider", provider)
                put("id_token", idToken)
            }.toString())
        }
        check(resp.status.isSuccess()) { "Cloud sign-in failed (HTTP ${resp.status.value})" }
        val obj = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        val session = CloudSession(
            userId = obj["user_id"]?.jsonPrimitive?.content ?: error("Sign-in response missing user_id"),
            provider = provider,
            accessToken = obj["access_token"]?.jsonPrimitive?.content ?: error("Sign-in response missing access_token"),
            expiresAtEpochSeconds = obj["expires_at"]?.jsonPrimitive?.longOrNull ?: 0L,
        )
        store.putString(KEY_USER_ID, session.userId)
        store.putString(KEY_PROVIDER, session.provider)
        store.putString(KEY_ACCESS_TOKEN, session.accessToken)
        store.putString(KEY_EXPIRES_AT, session.expiresAtEpochSeconds.toString())
        return session
    }

    override suspend fun currentSession(): CloudSession? {
        val token = store.getString(KEY_ACCESS_TOKEN)?.takeIf { it.isNotBlank() } ?: return null
        val userId = store.getString(KEY_USER_ID)?.takeIf { it.isNotBlank() } ?: return null
        val provider = store.getString(KEY_PROVIDER)?.takeIf { it.isNotBlank() } ?: "google"
        val exp = store.getString(KEY_EXPIRES_AT)?.toLongOrNull() ?: 0L
        return CloudSession(userId, provider, token, exp)
    }

    override suspend fun signOut() {
        listOf(KEY_USER_ID, KEY_PROVIDER, KEY_ACCESS_TOKEN, KEY_EXPIRES_AT).forEach { store.remove(it) }
    }

    override suspend fun deleteAccountAndAllData() {
        val session = currentSession() ?: return
        val resp = http.delete("${config.baseUrl}/v1/account") {
            header(HttpHeaders.Authorization, "Bearer ${session.accessToken}")
        }
        check(resp.status.isSuccess()) { "Account deletion failed (HTTP ${resp.status.value})" }
        signOut()
    }

    companion object {
        private const val KEY_USER_ID = "cloud.account.user_id"
        private const val KEY_PROVIDER = "cloud.account.provider"
        private const val KEY_ACCESS_TOKEN = "cloud.account.access_token"
        private const val KEY_EXPIRES_AT = "cloud.account.expires_at"
    }
}
