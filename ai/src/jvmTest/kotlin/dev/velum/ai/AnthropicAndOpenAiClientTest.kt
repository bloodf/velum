package dev.velum.ai

import dev.velum.ai.engine.AudioInput
import dev.velum.ai.engine.LlmRequest
import dev.velum.ai.openai.OpenAiLlmEngine
import dev.velum.ai.openai.OpenAiTranscriber
import dev.velum.core.security.InMemorySecureStore
import dev.velum.core.settings.AiApiTask
import dev.velum.core.settings.ApiProtocolMode
import dev.velum.core.settings.ApiProviderPreset
import dev.velum.core.settings.SettingsRepository
import dev.velum.core.settings.TaskModelBinding
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class AnthropicAndOpenAiClientTest {

    private fun mockHttp(engine: MockEngine): HttpClient = HttpClient(engine) {
        install(ContentNegotiation) {
            json(OpenAiCompatibleClient.defaultJson)
        }
    }

    @Test
    fun anthropicOfficialAndCustomProxy_fetchModelsAndCompleteMessages(): Unit = runBlocking {
        var sawXApiKey = false
        var sawAnthropicVersion = false
        var temperatureRetryCount = 0

        val engine = MockEngine { req ->
            val url = req.url.toString()
            sawXApiKey = req.headers["x-api-key"] == "sk-ant-test"
            sawAnthropicVersion = req.headers["anthropic-version"] == OpenAiCompatibleClient.ANTHROPIC_API_VERSION
            when {
                url.contains("/models") -> respond(
                    content = """{
                      "data": [
                        {"id":"claude-sonnet-4-5","display_name":"Claude Sonnet 4.5"},
                        {"id":"claude-opus-4-1","display_name":"Claude Opus 4.1"}
                      ]
                    }""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                url.endsWith("/messages") -> {
                    val bodyText = (req.body as io.ktor.http.content.TextContent).text
                    if (bodyText.contains("\"temperature\"")) {
                        temperatureRetryCount++
                        respond(
                            """{"error":{"message":"Unsupported parameter: temperature"}}""",
                            HttpStatusCode.BadRequest,
                            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    } else {
                        assertTrue(bodyText.contains("\"system\":\"Be concise\""))
                        respond(
                            content = """{"content":[{"type":"text","text":"## Meeting Summary"},{"type":"text","text":"- Shipped Velum"}]}""",
                            status = HttpStatusCode.OK,
                            headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                }
                else -> respond("unexpected $url", HttpStatusCode.NotFound)
            }
        }
        val client = OpenAiCompatibleClient(mockHttp(engine))

        // 1. Official Anthropic model fetch
        val models = client.listModels("https://api.anthropic.com/v1", "sk-ant-test", ApiProtocolMode.AnthropicCompatible)
        assertTrue(sawXApiKey && sawAnthropicVersion)
        assertEquals(listOf("claude-opus-4-1", "claude-sonnet-4-5"), models.map { it.id })
        assertEquals("Claude Sonnet 4.5", models.last().ownedBy)

        // 2. Custom Anthropic-compatible proxy chat completion with temperature retry
        val reply = client.chatCompletion(
            baseUrl = "https://proxy.example.com/anthropic/v1",
            apiKey = "sk-ant-test",
            model = "claude-sonnet-4-5",
            messages = listOf(
                ChatMessage("system", "Be concise"),
                ChatMessage("user", "Summarize this call"),
            ),
            protocol = ApiProtocolMode.AnthropicCompatible,
        )
        assertEquals(1, temperatureRetryCount)
        assertEquals("## Meeting Summary\n- Shipped Velum", reply)
        Unit
    }

    @Test
    fun llmEngineRoutesAnthropicProfile_andTranscriberRejectsAnthropicWithClearMessage(): Unit = runBlocking {
        val store = InMemorySecureStore()
        val settings = SettingsRepository(store)
        settings.load()
        val anthropic = settings.createProfile(ApiProviderPreset.Anthropic)
        settings.setProfileApiKey(anthropic.id, "sk-ant-live")
        settings.setTaskBinding(AiApiTask.Summary, TaskModelBinding(profileId = anthropic.id, modelId = "claude-sonnet-4-5"))
        settings.setTaskBinding(AiApiTask.Transcription, TaskModelBinding(profileId = anthropic.id, modelId = "claude-sonnet-4-5"))

        val engine = MockEngine { req ->
            assertTrue(req.url.toString().endsWith("/messages"))
            assertEquals("sk-ant-live", req.headers["x-api-key"])
            respond(
                """{"content":[{"type":"text","text":"Anthropic summary OK"}]}""",
                HttpStatusCode.OK,
                headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = OpenAiCompatibleClient(mockHttp(engine))
        val llm = OpenAiLlmEngine(client, settings)
        val res = llm.complete(LlmRequest(systemPrompt = "Sys", userPrompt = "User", apiTask = AiApiTask.Summary), modelId = "")
        assertEquals("Anthropic summary OK", res.text)

        val transcriber = OpenAiTranscriber(client, settings)
        val err = assertFailsWith<AiApiException> {
            transcriber.transcribe(AudioInput("a.wav", ByteArray(64), 16_000), modelId = "")
        }
        assertTrue(err.message.contains("Anthropic-mode"))
        Unit
    }
}
