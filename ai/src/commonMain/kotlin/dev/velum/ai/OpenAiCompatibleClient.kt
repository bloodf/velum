package dev.velum.ai

import dev.velum.ai.audio.PcmWav
import dev.velum.core.integrations.ChatGptOAuth
import dev.velum.core.model.AiModelInfo
import dev.velum.core.settings.AiBaseUrl
import dev.velum.core.settings.ApiProtocolMode
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class OpenAiCompatibleClient(
    private val httpClient: HttpClient,
    private val json: Json = defaultJson,
) {
    suspend fun listModels(
        baseUrl: String,
        apiKey: String,
        protocol: ApiProtocolMode = ApiProtocolMode.OpenAiCompatible,
    ): List<AiModelInfo> {
        val url = when (protocol) {
            ApiProtocolMode.OpenAiCompatible, ApiProtocolMode.ChatGptOAuth -> joinUrl(baseUrl, "models")
            ApiProtocolMode.AnthropicCompatible -> joinUrl(baseUrl, "models") + "?limit=100"
        }
        val response = httpClient.get(url) {
            when (protocol) {
                ApiProtocolMode.OpenAiCompatible, ApiProtocolMode.ChatGptOAuth -> {
                    if (apiKey.isNotBlank()) bearerAuth(apiKey)
                }
                ApiProtocolMode.AnthropicCompatible -> {
                    if (apiKey.isNotBlank()) header("x-api-key", apiKey)
                    header("anthropic-version", ANTHROPIC_API_VERSION)
                }
            }
        }
        if (!response.status.isSuccess()) {
            throw AiApiException(
                status = response.status.value,
                message = ApiErrorSanitizer.httpFailure("GET /models", response.status.value),
            )
        }
        val body = response.body<ModelsResponse>()
        val mapped = body.data.map { dto ->
            AiModelInfo(
                id = dto.id,
                ownedBy = dto.displayName?.takeIf { it.isNotBlank() }
                    ?: dto.ownedBy?.takeIf { it.isNotBlank() }
                    ?: when (protocol) {
                        ApiProtocolMode.AnthropicCompatible -> "anthropic"
                        ApiProtocolMode.ChatGptOAuth -> "openai"
                        ApiProtocolMode.OpenAiCompatible -> null
                    },
            )
        }.sortedBy { it.id }
        return if (protocol == ApiProtocolMode.ChatGptOAuth) ChatGptOAuth.filterChatModels(mapped) else mapped
    }

    suspend fun transcribe(
        baseUrl: String,
        apiKey: String,
        model: String,
        filename: String,
        audioBytes: ByteArray,
        language: String? = null,
        prompt: String? = null,
    ): TranscriptionResult {
        val url = joinUrl(baseUrl, "audio/transcriptions")
        val response = httpClient.post(url) {
            if (apiKey.isNotBlank()) bearerAuth(apiKey)
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append("model", model)
                        if (language != null) append("language", language)
                        if (!prompt.isNullOrBlank()) append("prompt", prompt)
                        append(
                            "file",
                            audioBytes,
                            Headers.build {
                                append(
                                    HttpHeaders.ContentType,
                                    PcmWav.contentTypeForFilename(filename),
                                )
                                append(
                                    HttpHeaders.ContentDisposition,
                                    "filename=\"$filename\"",
                                )
                            },
                        )
                    },
                ),
            )
        }
        if (!response.status.isSuccess()) {
            throw AiApiException(
                status = response.status.value,
                message = ApiErrorSanitizer.httpFailure("POST /audio/transcriptions", response.status.value),
            )
        }
        val body = response.body<TranscriptionResponse>()
        return TranscriptionResult(text = body.text)
    }

    suspend fun chatCompletion(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double? = 0.3,
        protocol: ApiProtocolMode = ApiProtocolMode.OpenAiCompatible,
    ): String {
        if (protocol == ApiProtocolMode.AnthropicCompatible) {
            return anthropicMessagesCompletion(baseUrl, apiKey, model, messages, temperature)
        }
        if (protocol == ApiProtocolMode.ChatGptOAuth) {
            return openAiResponsesCompletion(baseUrl, apiKey, model, messages)
        }
        val url = joinUrl(baseUrl, "chat/completions")
        suspend fun post(temperature: Double?): HttpResponse = httpClient.post(url) {
            if (apiKey.isNotBlank()) bearerAuth(apiKey)
            contentType(ContentType.Application.Json)
            setBody(
                ChatCompletionRequest(
                    model = model,
                    messages = messages,
                    temperature = temperature,
                ),
            )
        }
        var response = post(temperature)
        // Reasoning models (OpenAI o-series, gpt-5, ...) accept only their default temperature and answer 400
        // "Unsupported value: 'temperature'". Ask once more without it instead of failing every summary.
        if (temperature != null && response.status == HttpStatusCode.BadRequest && mentionsTemperature(response)) {
            response = post(null)
        }
        if (!response.status.isSuccess()) {
            throw AiApiException(
                status = response.status.value,
                message = ApiErrorSanitizer.httpFailure("POST /chat/completions", response.status.value),
            )
        }
        val body = response.body<ChatCompletionResponse>()
        // content is null for refusals and for some reasoning models; an empty note must not be saved as a summary.
        val content = body.choices.firstOrNull()?.message?.content
        if (content.isNullOrBlank()) throw AiApiException(response.status.value, EMPTY_CHAT_COMPLETION_MESSAGE)
        return content
    }

    private suspend fun anthropicMessagesCompletion(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        temperature: Double?,
    ): String {
        val url = joinUrl(baseUrl, "messages")
        val systemText = messages.filter { it.role == "system" }
            .joinToString("\n\n") { it.content }
            .takeIf { it.isNotBlank() }
        val nonSystem = messages.filter { it.role != "system" }
            .ifEmpty { listOf(ChatMessage(role = "user", content = "")) }
        suspend fun post(temp: Double?): HttpResponse = httpClient.post(url) {
            if (apiKey.isNotBlank()) header("x-api-key", apiKey)
            header("anthropic-version", ANTHROPIC_API_VERSION)
            contentType(ContentType.Application.Json)
            setBody(
                AnthropicMessagesRequest(
                    model = model,
                    maxTokens = 4096,
                    system = systemText,
                    messages = nonSystem,
                    temperature = temp,
                ),
            )
        }
        var response = post(temperature)
        if (temperature != null && response.status == HttpStatusCode.BadRequest && mentionsTemperature(response)) {
            response = post(null)
        }
        if (!response.status.isSuccess()) {
            throw AiApiException(
                status = response.status.value,
                message = ApiErrorSanitizer.httpFailure("POST /messages", response.status.value),
            )
        }
        val body = response.body<AnthropicMessagesResponse>()
        val content = body.content
            .filter { it.type == "text" && !it.text.isNullOrBlank() }
            .joinToString("\n") { it.text.orEmpty() }
            .trim()
        if (content.isBlank()) throw AiApiException(response.status.value, EMPTY_CHAT_COMPLETION_MESSAGE)
        return content
    }

    /**
     * OpenAI Responses API (`POST /v1/responses`) used by Sign in with ChatGPT OAuth tokens.
     */
    private suspend fun openAiResponsesCompletion(
        baseUrl: String,
        accessToken: String,
        model: String,
        messages: List<ChatMessage>,
    ): String {
        val url = joinUrl(baseUrl, "responses")
        val instructions = messages.filter { it.role == "system" }
            .joinToString("\n\n") { it.content }
            .takeIf { it.isNotBlank() }
        val userTurns = messages.filter { it.role != "system" }
            .ifEmpty { listOf(ChatMessage(role = "user", content = "")) }
        val payload = buildJsonObject {
            put("model", model)
            if (instructions != null) put("instructions", instructions)
            put(
                "input",
                buildJsonArray {
                    userTurns.forEach { msg ->
                        add(
                            buildJsonObject {
                                put("type", "message")
                                put("role", if (msg.role == "assistant") "assistant" else "user")
                                put(
                                    "content",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("type", "input_text")
                                                put("text", msg.content)
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    }
                },
            )
            put("stream", false)
            put("store", false)
        }.toString()

        val response = httpClient.post(url) {
            bearerAuth(accessToken)
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
        if (!response.status.isSuccess()) {
            throw AiApiException(
                status = response.status.value,
                message = ApiErrorSanitizer.httpFailure("POST /responses", response.status.value),
            )
        }
        val text = extractResponsesOutputText(response.bodyAsText())
        if (text.isBlank()) throw AiApiException(response.status.value, EMPTY_CHAT_COMPLETION_MESSAGE)
        return text
    }

    internal fun extractResponsesOutputText(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        // Handle SSE streams gracefully if an upstream proxy forces streaming.
        if (trimmed.startsWith("event:") || trimmed.startsWith("data:")) {
            val deltas = StringBuilder()
            for (line in trimmed.lines()) {
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") continue
                val obj = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                obj["delta"]?.jsonPrimitive?.content?.let { deltas.append(it) }
                if (deltas.isEmpty()) {
                    obj["response"]?.jsonObject?.let { resp ->
                        val fallback = extractFromResponsesJsonObject(resp)
                        if (fallback.isNotBlank()) deltas.append(fallback)
                    }
                }
            }
            if (deltas.isNotEmpty()) return deltas.toString().trim()
        }
        val obj = runCatching { json.parseToJsonElement(trimmed).jsonObject }.getOrNull() ?: return ""
        return extractFromResponsesJsonObject(obj)
    }

    private fun extractFromResponsesJsonObject(obj: kotlinx.serialization.json.JsonObject): String {
        obj["output_text"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }?.let { return it.trim() }
        val output = obj["output"]?.jsonArray ?: return ""
        return buildString {
            for (item in output) {
                val contentArr = item.jsonObject["content"]?.jsonArray ?: continue
                for (block in contentArr) {
                    val blockObj = block.jsonObject
                    val t = blockObj["text"]?.jsonPrimitive?.content
                    if (!t.isNullOrBlank()) {
                        if (isNotEmpty()) append('\n')
                        append(t)
                    }
                }
            }
        }.trim()
    }

    /** Only checks the error body for the parameter name; the body itself is never surfaced or logged. */
    private suspend fun mentionsTemperature(response: HttpResponse): Boolean =
        runCatching { response.bodyAsText() }.getOrDefault("").contains("temperature", ignoreCase = true)

    companion object {
        const val ANTHROPIC_API_VERSION = "2023-06-01"

        val defaultJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
            explicitNulls = false
        }

        fun joinUrl(baseUrl: String, path: String): String {
            val base = AiBaseUrl.normalizeAndValidate(baseUrl)
            val p = path.trimStart('/')
            return "$base/$p"
        }
    }
}

class AiApiException(val status: Int, override val message: String) : Exception(message)

/** Matches the UI's "model produced no text" mapping, so the failure is shown localized. */
const val EMPTY_CHAT_COMPLETION_MESSAGE = "API chat model returned empty text"

/** Thrown when an API-mode task runs without a configured key. */
class MissingApiKeyException(
    override val message: String =
        "API key required. Add your OpenAI-compatible key in Settings → AI provider.",
) : IllegalStateException(message)

@Serializable
data class ChatMessage(
    val role: String,
    val content: String,
)

@Serializable
data class TranscriptionResult(val text: String)

@Serializable
private data class ModelsResponse(val data: List<ModelDto> = emptyList())

@Serializable
private data class ModelDto(
    val id: String,
    @SerialName("owned_by") val ownedBy: String? = null,
    @SerialName("display_name") val displayName: String? = null,
)

@Serializable
private data class TranscriptionResponse(val text: String = "")

@Serializable
private data class ChatCompletionRequest(
    val model: String,
    val messages: List<ChatMessage>,
    /** Omitted when null (explicitNulls = false): the provider's default applies. */
    val temperature: Double? = null,
)

@Serializable
private data class ChatCompletionResponse(
    val choices: List<Choice> = emptyList(),
) {
    @Serializable
    data class Choice(val message: ResponseMessage? = null)

    @Serializable
    data class ResponseMessage(val role: String? = null, val content: String? = null)
}

@Serializable
private data class AnthropicMessagesRequest(
    val model: String,
    @SerialName("max_tokens") val maxTokens: Int,
    val system: String? = null,
    val messages: List<ChatMessage>,
    val temperature: Double? = null,
)

@Serializable
private data class AnthropicMessagesResponse(
    val content: List<ContentBlock> = emptyList(),
) {
    @Serializable
    data class ContentBlock(
        val type: String = "",
        val text: String? = null,
    )
}
