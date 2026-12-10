package dev.velum.core.settings

import dev.velum.core.integrations.IntegrationConfig
import dev.velum.core.integrations.MultiProviderOAuthStore
import dev.velum.core.integrations.OAuthPkceChallenge
import dev.velum.core.integrations.OAuthProvider
import dev.velum.core.integrations.OAuthTokenBundle
import dev.velum.core.security.InMemorySecureStore
import dev.velum.core.sync.PairedPeerStore
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrePublishSecurityFixesTest {

    @Test
    fun isLoopbackMatchesOnlyLocalhostAndLoopback() {
        assertTrue(AiBaseUrl.isLoopback("http://localhost:11434/v1"))
        assertTrue(AiBaseUrl.isLoopback("http://127.0.0.1:1234/v1"))
        assertTrue(AiBaseUrl.isLoopback("http://[::1]:8080/v1"))
        assertTrue(AiBaseUrl.isLoopback("http://10.0.2.2:11434/v1"))
        assertFalse(AiBaseUrl.isLoopback("https://api.openai.com/v1"))
        assertFalse(AiBaseUrl.isLoopback("https://api.anthropic.com/v1"))
        assertFalse(AiBaseUrl.isLoopback("http://169.254.169.254/latest"))
    }

    @Test
    fun oauthCallbackRequiresExactRedirectPathMatch() {
        val pkce = OAuthPkceChallenge.generate()
        val expected = "http://127.0.0.1:43210/callback"
        val valid = "$expected?code=abc123&state=${pkce.state}"
        val spoofingPrefix = "$expected.evil.example/hijack?code=abc123&state=${pkce.state}"

        assertEquals("abc123", pkce.parseAndVerifyCallbackCode(valid, expected))
        assertNull(pkce.parseAndVerifyCallbackCode(spoofingPrefix, expected))
    }

    @Test
    fun multiProviderOAuthAndPairedPeerStoreClearAllCompletely() = runTest {
        val store = InMemorySecureStore()
        val oauth = MultiProviderOAuthStore(store)
        val peers = PairedPeerStore(store)

        oauth.saveUserClientIdOverride(OAuthProvider.Google, "client-123")
        oauth.saveTokens(OAuthProvider.Google, OAuthTokenBundle(accessToken = "tok-g"))
        oauth.saveTokens(OAuthProvider.Microsoft, OAuthTokenBundle(accessToken = "tok-m"))
        store.putString(PairedPeerStore.KEY_LOCAL_IDENTITY, "fixture-identity")
        store.putString(PairedPeerStore.KEY_PAIRED_PEERS, "[]")

        oauth.clearAll()
        peers.clearAll()

        assertNull(oauth.loadTokens(OAuthProvider.Google))
        assertNull(oauth.loadTokens(OAuthProvider.Microsoft))
        assertNull(oauth.effectiveClientId(OAuthProvider.Google, IntegrationConfig.defaults()))
        assertNull(store.getString(PairedPeerStore.KEY_LOCAL_IDENTITY))
        assertNull(store.getString(PairedPeerStore.KEY_PAIRED_PEERS))
    }

    @Test
    fun oauthDefaultScopesAreLeastPrivilege() {
        assertFalse("https://www.googleapis.com/auth/documents" in OAuthProvider.Google.defaultScopes)
        assertTrue("https://www.googleapis.com/auth/drive.file" in OAuthProvider.Google.defaultScopes)
        assertTrue("https://www.googleapis.com/auth/gmail.compose" in OAuthProvider.Google.defaultScopes)
        assertFalse("ChatMessage.Send" in OAuthProvider.Microsoft.defaultScopes)
        assertFalse("Files.ReadWrite" in OAuthProvider.Microsoft.defaultScopes)
        assertTrue("Calendars.Read" in OAuthProvider.Microsoft.defaultScopes)
    }
}
