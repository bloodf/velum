package dev.velum.cloud.store

import dev.velum.core.cloud.CloudAccountContract
import dev.velum.core.cloud.ManagedIntegrationsContract
import io.ktor.client.HttpClient
import io.ktor.client.request.delete
import io.ktor.client.request.get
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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Store-only server-brokered OAuth integrations client (Google, Microsoft, Notion, Slack, #82).
 */
class ManagedIntegrationBrokerClient(
    private val config: StoreCloudConfig,
    private val http: HttpClient,
    private val account: CloudAccountContract,
) : ManagedIntegrationsContract {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun listConnectedProviders(): List<String> {
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val resp = http.get("${config.baseUrl}/v1/integrations") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        check(resp.status.isSuccess()) { "List managed integrations failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["providers"]?.jsonArray
            ?.map { it.jsonPrimitive.content }.orEmpty()
    }

    override suspend fun connectUrl(provider: String): String {
        val safeProvider = requireSafeProvider(provider)
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val resp = http.post("${config.baseUrl}/v1/integrations/$safeProvider/connect-url") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        check(resp.status.isSuccess()) { "Connect URL failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["url"]?.jsonPrimitive?.content
            ?: error("Broker response missing url")
    }

    override suspend fun disconnect(provider: String) {
        val safeProvider = requireSafeProvider(provider)
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val resp = http.delete("${config.baseUrl}/v1/integrations/$safeProvider") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        check(resp.status.isSuccess()) { "Disconnect $safeProvider failed (HTTP ${resp.status.value})" }
    }

    override suspend fun exportNoteViaBroker(
        provider: String,
        destinationId: String,
        title: String,
        markdown: String,
    ): String {
        val safeProvider = requireSafeProvider(provider)
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val resp = http.post("${config.baseUrl}/v1/integrations/$safeProvider/export") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("destination_id", destinationId)
                put("title", title)
                put("markdown", markdown)
            }.toString())
        }
        check(resp.status.isSuccess()) { "Managed export to $safeProvider failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["remote_id"]?.jsonPrimitive?.content
            ?: error("Managed export response missing remote_id")
    }

    private companion object {
        private val SAFE_PROVIDER = Regex("^[a-zA-Z0-9._-]{1,64}$")

        fun requireSafeProvider(provider: String): String {
            val trimmed = provider.trim()
            require(SAFE_PROVIDER.matches(trimmed) && trimmed != "." && trimmed != ".." && !trimmed.contains("..")) {
                "Invalid integration provider identifier"
            }
            return trimmed
        }
    }
}
