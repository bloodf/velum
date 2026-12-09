package dev.velum.cloud.store

import dev.velum.core.cloud.CloudAccountContract
import dev.velum.core.cloud.CloudBillingContract
import dev.velum.core.cloud.CloudSubscriptionEntitlement
import io.ktor.client.HttpClient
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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Store-only Play Billing & StoreKit 2 server-side receipt verification client (#79).
 */
class StoreBillingClient(
    private val config: StoreCloudConfig,
    private val http: HttpClient,
    private val account: CloudAccountContract,
) : CloudBillingContract {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun verifyPurchase(
        store: String,
        productId: String,
        receiptOrToken: String,
    ): CloudSubscriptionEntitlement {
        require(store in setOf("google_play", "app_store")) { "Unsupported store: $store" }
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val resp = http.post("${config.baseUrl}/v1/billing/verify") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("store", store)
                put("product_id", productId)
                put("receipt_or_token", receiptOrToken)
            }.toString())
        }
        check(resp.status.isSuccess()) { "Billing verification failed (HTTP ${resp.status.value})" }
        return parseEntitlement(resp.bodyAsText())
    }

    override suspend fun restoreEntitlement(): CloudSubscriptionEntitlement {
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val resp = http.get("${config.baseUrl}/v1/billing/entitlement") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        check(resp.status.isSuccess()) { "Entitlement restore failed (HTTP ${resp.status.value})" }
        return parseEntitlement(resp.bodyAsText())
    }

    private fun parseEntitlement(raw: String): CloudSubscriptionEntitlement {
        val obj = json.parseToJsonElement(raw).jsonObject
        return CloudSubscriptionEntitlement(
            active = obj["active"]?.jsonPrimitive?.booleanOrNull == true,
            planId = obj["plan_id"]?.jsonPrimitive?.content ?: "free",
            store = obj["store"]?.jsonPrimitive?.content ?: "none",
            inGracePeriod = obj["in_grace_period"]?.jsonPrimitive?.booleanOrNull == true,
            expiresAtEpochSeconds = obj["expires_at"]?.jsonPrimitive?.longOrNull ?: 0L,
        )
    }
}
