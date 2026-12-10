package dev.velum.cloud.store

import dev.velum.core.bundle.SealedBundle
import dev.velum.core.cloud.CloudAccountContract
import dev.velum.core.cloud.CloudBackupRelayContract
import dev.velum.core.sync.SyncTransportLink
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Store-only client-side E2EE cloud backup & opaque P2P sync relay transport (#81).
 *
 * All backups are sealed client-side with [SealedBundle] BEFORE upload — the server only ever sees
 * authenticated ciphertext (`VLMB...`) and can never read user data.
 */
class CloudBackupRelayClient(
    private val config: StoreCloudConfig,
    private val http: HttpClient,
    private val account: CloudAccountContract,
    private val kdfIterations: Int = SealedBundle.DEFAULT_ITERATIONS,
) : CloudBackupRelayContract {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun uploadEncryptedBackup(
        backupId: String,
        passphrase: String,
        plaintext: ByteArray,
    ): String {
        val safeBackupId = requireSafePathSegment(backupId, "backupId")
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val ciphertext = SealedBundle.seal(passphrase, plaintext, iterations = kdfIterations)
        val resp = http.put("${config.baseUrl}/v1/backup/$safeBackupId") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.OctetStream)
            setBody(ciphertext)
        }
        check(resp.status.isSuccess()) { "Encrypted backup upload failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["etag"]?.jsonPrimitive?.content ?: safeBackupId
    }

    override suspend fun downloadEncryptedBackup(backupId: String, passphrase: String): ByteArray {
        val safeBackupId = requireSafePathSegment(backupId, "backupId")
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val resp = http.get("${config.baseUrl}/v1/backup/$safeBackupId") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        check(resp.status.isSuccess()) { "Encrypted backup download failed (HTTP ${resp.status.value})" }
        val ciphertext = resp.bodyAsBytes()
        return SealedBundle.open(passphrase, ciphertext)
    }

    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun openRelayTransport(sessionToken: String): SyncTransportLink {
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        return object : SyncTransportLink {
            override suspend fun sendFrame(frame: ByteArray) {
                val resp = http.post("${config.baseUrl}/v1/relay/send") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    contentType(ContentType.Application.Json)
                    setBody(buildJsonObject {
                        put("session_token", sessionToken)
                        put("frame_base64", Base64.encode(frame))
                    }.toString())
                }
                check(resp.status.isSuccess()) { "Cloud relay send failed (HTTP ${resp.status.value})" }
            }

            override suspend fun receiveFrame(): ByteArray? {
                val resp = http.get("${config.baseUrl}/v1/relay/poll") {
                    header(HttpHeaders.Authorization, "Bearer $token")
                    header("X-Velum-Relay-Token", sessionToken)
                }
                if (resp.status.value == 204) return null
                check(resp.status.isSuccess()) { "Cloud relay poll failed (HTTP ${resp.status.value})" }
                val b64 = json.parseToJsonElement(resp.bodyAsText()).jsonObject["frame_base64"]?.jsonPrimitive?.content
                    ?: return null
                return Base64.decode(b64)
            }

            override suspend fun close() {}
        }
    }

    private companion object {
        private val SAFE_SEGMENT = Regex("^[a-zA-Z0-9._-]{1,64}$")

        fun requireSafePathSegment(value: String, name: String): String {
            val trimmed = value.trim()
            require(SAFE_SEGMENT.matches(trimmed) && trimmed != "." && trimmed != ".." && !trimmed.contains("..")) {
                "Invalid $name path segment"
            }
            return trimmed
        }
    }
}
