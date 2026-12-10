package dev.velum.ai

import dev.velum.core.integrations.ChatGptOAuth
import dev.velum.core.integrations.ChatGptOAuthSession
import dev.velum.core.integrations.ChatGptOAuthStore
import dev.velum.core.security.InMemorySecureStore
import dev.velum.core.settings.ApiProtocolMode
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
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ChatGptResponsesClientTest {

    @Test
    fun chatCompletion_usesOpenAiResponsesEndpointForChatGptOAuth(): Unit = runBlocking {
        var seenUrl = ""
        var seenAuth = ""
        val engine = MockEngine { req ->
            seenUrl = req.url.toString()
            seenAuth = req.headers[HttpHeaders.Authorization].orEmpty()
            respond(
                content = """{"id":"resp_1","output":[{"type":"message","content":[{"type":"output_text","text":"Action items ready."}]}]}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val http = HttpClient(engine) {
            install(ContentNegotiation) { json(OpenAiCompatibleClient.defaultJson) }
        }
        val client = OpenAiCompatibleClient(http)
        val out = client.chatCompletion(
            baseUrl = ChatGptOAuth.API_RESOURCE,
            apiKey = "oauth-access-token",
            model = "gpt-5-mini",
            messages = listOf(
                ChatMessage("system", "Summarize briefly."),
                ChatMessage("user", "Meeting notes"),
            ),
            protocol = ApiProtocolMode.ChatGptOAuth,
        )
        assertEquals("https://api.openai.com/v1/responses", seenUrl)
        assertEquals("Bearer oauth-access-token", seenAuth)
        assertEquals("Action items ready.", out)
        Unit
    }

    @Test
    fun getValidAccessToken_proactivelyRefreshesNearExpiry(): Unit = runBlocking {
        var refreshCalls = 0
        val engine = MockEngine { req ->
            assertEquals(ChatGptOAuth.TOKEN_ENDPOINT, req.url.toString())
            refreshCalls++
            respond(
                content = """{"access_token":"fresh-token-999","refresh_token":"fresh-rt-999","expires_in":3600,"scope":"openid chatgpt.tokens.use.direct"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val http = HttpClient(engine)
        val store = ChatGptOAuthStore(InMemorySecureStore())
        store.save(
            ChatGptOAuthSession(
                accessToken = "old-token",
                refreshToken = "old-rt",
                expiresAtEpochSeconds = 1_030L,
                clientId = "client-1",
                hostId = "urn:uuid:1",
            ),
        )
        val token = ChatGptOAuthClient.getValidAccessToken(
            httpClient = http,
            store = store,
            nowEpochSeconds = { 1_000L },
        )
        assertEquals("fresh-token-999", token)
        assertEquals(1, refreshCalls)
        assertTrue(store.load()?.refreshToken == "fresh-rt-999")
        Unit
    }
}
