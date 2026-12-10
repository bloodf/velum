package dev.velum.core.integrations

import dev.velum.core.model.AiModelInfo
import dev.velum.core.security.InMemorySecureStore
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class ChatGptOAuthTest {

    @Test
    fun createAuthorizationRequest_usesDynamicClientIdFirstAndReusesIssuedClientId() {
        val first = ChatGptOAuth.createAuthorizationRequest(port = 43210)
        assertEquals("http://127.0.0.1:43210/callback", first.redirectUri)
        assertEquals(ChatGptOAuth.DYNAMIC_CLIENT_ID, first.clientId)
        assertTrue(first.hostId.startsWith("urn:uuid:"))
        assertTrue(first.authorizeUrl.startsWith(ChatGptOAuth.AUTHORIZE_ENDPOINT))
        assertTrue(first.authorizeUrl.contains("client_id=dynamic_agent_client"))
        assertTrue(first.authorizeUrl.contains("agent_name_hint=Velum"))
        assertTrue(first.authorizeUrl.contains("code_challenge_method=S256"))
        assertTrue(first.authorizeUrl.contains("chatgpt.tokens.use.direct"))
        assertFalse(first.toString().contains(first.codeVerifier))
        assertFalse(first.toString().contains(first.state))

        val second = ChatGptOAuth.createAuthorizationRequest(
            port = 43211,
            existingClientId = "issued-client-123",
            existingHostId = first.hostId,
        )
        assertEquals("issued-client-123", second.clientId)
        assertEquals(first.hostId, second.hostId)
        assertTrue(second.authorizeUrl.contains("client_id=issued-client-123"))
        assertFalse(second.authorizeUrl.contains("agent_name_hint="))
    }

    @Test
    fun parseCallback_verifiesStateAndExtractsCodeAndClientId() {
        val res = ChatGptOAuth.parseCallback(
            query = "code=auth-code-xyz&state=expected-state-123&client_id=dyn-456",
            expectedState = "expected-state-123",
        )
        assertEquals("auth-code-xyz", res.code)
        assertEquals("dyn-456", res.issuedClientId)

        assertFailsWith<IllegalArgumentException> {
            ChatGptOAuth.parseCallback("code=auth-code-xyz&state=wrong", "expected-state-123")
        }
        assertFailsWith<IllegalStateException> {
            ChatGptOAuth.parseCallback("error=access_denied&state=expected-state-123", "expected-state-123")
        }
    }

    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun parseIdTokenIdentity_decodesEmailAndName() {
        val header = Base64.UrlSafe.encode("""{"alg":"RS256"}""".encodeToByteArray()).trimEnd('=')
        val payload = Base64.UrlSafe.encode("""{"email":"user@example.com","name":"Test User"}""".encodeToByteArray()).trimEnd('=')
        val id = ChatGptOAuth.parseIdTokenIdentity("$header.$payload.sig")
        assertEquals("user@example.com", id.email)
        assertEquals("Test User", id.name)
    }

    @Test
    fun pickPreferredModel_filtersNonChatAndPrefersGpt5Mini() {
        val models = listOf(
            AiModelInfo("whisper-1"),
            AiModelInfo("text-embedding-3-large"),
            AiModelInfo("gpt-4o"),
            AiModelInfo("gpt-5-mini"),
            AiModelInfo("dall-e-3"),
        )
        val filtered = ChatGptOAuth.filterChatModels(models).map { it.id }
        assertEquals(listOf("gpt-4o", "gpt-5-mini"), filtered)
        assertEquals("gpt-5-mini", ChatGptOAuth.pickPreferredModel(models))
    }

    @Test
    fun store_retainsHostAndClientIdAcrossSignOutAndRedactsToString(): Unit = runBlocking {
        val store = ChatGptOAuthStore(InMemorySecureStore())
        val session = ChatGptOAuthSession(
            accessToken = "at-secret-123",
            refreshToken = "rt-secret-456",
            expiresAtEpochSeconds = 9_999_999_999L,
            clientId = "client-abc",
            hostId = "urn:uuid:00000000-0000-4000-8000-000000000001",
            email = "user@example.com",
        )
        assertFalse(session.toString().contains("at-secret-123"))
        assertFalse(session.toString().contains("rt-secret-456"))

        store.save(session)
        assertEquals("user@example.com", store.load()?.email)

        val prev = store.signOut()
        assertNotNull(prev)
        val after = assertNotNull(store.load())
        assertFalse(after.isSignedIn)
        assertEquals("", after.accessToken)
        assertNull(after.refreshToken)
        assertEquals("client-abc", after.clientId)
        assertEquals("urn:uuid:00000000-0000-4000-8000-000000000001", after.hostId)
        Unit
    }
}
