package dev.velum.cloud.store

import dev.velum.core.cloud.CloudAccountContract
import dev.velum.core.cloud.CloudQuotaStatus
import dev.velum.core.cloud.HostedAiContract
import dev.velum.core.cloud.HostedAiResult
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
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Store-only hosted metered AI client with clean fallback to Local when quota is exhausted (#80).
 */
class HostedAiClient(
    private val config: StoreCloudConfig,
    private val http: HttpClient,
    private val account: CloudAccountContract,
) : HostedAiContract {
    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun fetchQuota(): CloudQuotaStatus {
        val token = account.currentSession()?.accessToken ?: error("Cloud sign-in required")
        val resp = http.get("${config.baseUrl}/v1/ai/quota") {
            header(HttpHeaders.Authorization, "Bearer $token")
        }
        check(resp.status.isSuccess()) { "Quota fetch failed (HTTP ${resp.status.value})" }
        return parseQuota(json.parseToJsonElement(resp.bodyAsText()).jsonObject)
    }

    @OptIn(ExperimentalEncodingApi::class)
    override suspend fun transcribeHosted(
        filename: String,
        mimeType: String,
        audioBytes: ByteArray,
        languageHint: String?,
    ): HostedAiResult {
        val token = account.currentSession()?.accessToken ?: return HostedAiResult.Failed("Cloud sign-in required")
        val resp = http.post("${config.baseUrl}/v1/ai/transcribe") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("filename", filename)
                put("mime_type", mimeType)
                put("audio_base64", Base64.encode(audioBytes))
                if (!languageHint.isNullOrBlank()) put("language", languageHint)
            }.toString())
        }
        return parseAiResponse(resp.status.value, resp.bodyAsText(), "transcript")
    }

    override suspend fun summarizeHosted(
        transcript: String,
        templateBody: String,
        outputLanguage: String,
    ): HostedAiResult {
        val token = account.currentSession()?.accessToken ?: return HostedAiResult.Failed("Cloud sign-in required")
        val resp = http.post("${config.baseUrl}/v1/ai/summarize") {
            header(HttpHeaders.Authorization, "Bearer $token")
            contentType(ContentType.Application.Json)
            setBody(buildJsonObject {
                put("transcript", transcript)
                put("template_body", templateBody)
                put("output_language", outputLanguage)
            }.toString())
        }
        return parseAiResponse(resp.status.value, resp.bodyAsText(), "summary_markdown")
    }

    private fun parseAiResponse(statusCode: Int, raw: String, textField: String): HostedAiResult {
        val obj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        if (statusCode == 402 && obj != null) {
            val quota = parseQuota(obj["quota"]?.jsonObject ?: obj)
            return HostedAiResult.QuotaExceededFallbackToLocal(quota)
        }
        if (statusCode !in 200..299 || obj == null) {
            return HostedAiResult.Failed("Hosted AI request failed (HTTP $statusCode)")
        }
        val text = obj[textField]?.jsonPrimitive?.content.orEmpty()
        val billed = obj["billed_minutes"]?.jsonPrimitive?.longOrNull ?: 0L
        val quota = parseQuota(obj["quota"]?.jsonObject ?: obj)
        return HostedAiResult.Success(text = text, billedMinutes = billed, quota = quota)
    }

    private fun parseQuota(obj: kotlinx.serialization.json.JsonObject): CloudQuotaStatus = CloudQuotaStatus(
        planId = obj["plan_id"]?.jsonPrimitive?.content ?: "free",
        usedMinutes = obj["used_minutes"]?.jsonPrimitive?.longOrNull ?: 0L,
        limitMinutes = obj["limit_minutes"]?.jsonPrimitive?.longOrNull ?: 0L,
        resetsAtEpochSeconds = obj["resets_at"]?.jsonPrimitive?.longOrNull ?: 0L,
    )
}
