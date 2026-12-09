package dev.velum.core.integrations

import dev.velum.core.security.InMemorySecureStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class OAuthPkceAndRegistryTest {

    @Test
    fun pkceChallenge_buildsValidS256AuthUrlsForGoogleAndMicrosoft() {
        val pkce = OAuthPkceChallenge.generate()
        assertTrue(pkce.codeVerifier.length >= 43)
        assertTrue(pkce.codeChallenge.length == 43)
        assertNotEquals(pkce.codeVerifier, pkce.codeChallenge)

        val googleUrl = OAuthAuthorizeUrl.build(
            provider = OAuthProvider.Google,
            clientId = "google-client-123",
            redirectUri = IntegrationConfig.DEFAULT_GOOGLE_REDIRECT,
            pkce = pkce,
        )
        assertTrue(googleUrl.startsWith("https://accounts.google.com/o/oauth2/v2/auth?"))
        assertTrue(googleUrl.contains("code_challenge_method=S256"))
        assertTrue(googleUrl.contains("drive.file"))
        assertTrue(googleUrl.contains("gmail.compose"))

        val msUrl = OAuthAuthorizeUrl.build(
            provider = OAuthProvider.Microsoft,
            clientId = "ms-client-456",
            redirectUri = IntegrationConfig.DEFAULT_MICROSOFT_REDIRECT,
            pkce = pkce,
        )
        assertTrue(msUrl.startsWith("https://login.microsoftonline.com/common/oauth2/v2.0/authorize?"))
        assertTrue(msUrl.contains("code_challenge_method=S256"))
        assertTrue(msUrl.contains("Calendars.ReadWrite"))
        assertTrue(msUrl.contains("offline_access"))
    }

    @Test
    fun multiProviderStore_persistsTokensAndUserClientIdOverride(): Unit = runBlocking {
        val store = MultiProviderOAuthStore(InMemorySecureStore())
        val emptyConfig = IntegrationConfig.defaults()
        assertEquals(IntegrationAuthStatus.BlockedMissingClient, store.status(OAuthProvider.Google, emptyConfig))
        assertEquals(IntegrationAuthStatus.BlockedMissingClient, store.status(OAuthProvider.Microsoft, emptyConfig))

        // User-supplied client ID override unblocks without build-time config
        store.saveUserClientIdOverride(OAuthProvider.Google, "user-google-id")
        assertEquals("user-google-id", store.effectiveClientId(OAuthProvider.Google, emptyConfig))
        assertEquals(IntegrationAuthStatus.Disconnected, store.status(OAuthProvider.Google, emptyConfig))

        store.saveTokens(
            OAuthProvider.Google,
            OAuthTokenBundle(accessToken = "acc-1", refreshToken = "ref-1", expiresAtEpochSeconds = 2000L, scope = "drive.file"),
        )
        assertEquals(IntegrationAuthStatus.Connected, store.status(OAuthProvider.Google, emptyConfig))
        assertEquals("acc-1", store.loadTokens(OAuthProvider.Google)?.accessToken)

        store.clearTokens(OAuthProvider.Google)
        assertNull(store.loadTokens(OAuthProvider.Google))
        assertEquals(IntegrationAuthStatus.Disconnected, store.status(OAuthProvider.Google, emptyConfig))
        Unit
    }

    @Test
    fun registry_hidesOAuthProvidersWhenUnconfigured_andListsWhenConfigured(): Unit = runBlocking {
        val webhook = WebhookSettingsStore(InMemorySecureStore())
        val hiddenRegistry = IntegrationRegistry(
            webhook = webhook,
            exportFolderConfigured = { false },
            googleCalendarClientConfigured = false,
            microsoft365ClientConfigured = false,
        )
        val hiddenIds = hiddenRegistry.listed().map { it.id }
        assertFalse(IntegrationId.GoogleWorkspace in hiddenIds)
        assertFalse(IntegrationId.Microsoft365 in hiddenIds)

        val configuredRegistry = IntegrationRegistry(
            webhook = webhook,
            exportFolderConfigured = { false },
            googleCalendarClientConfigured = true,
            microsoft365ClientConfigured = true,
            googleConnected = { true },
            microsoftConnected = { false },
        )
        val listed = configuredRegistry.listed()
        assertTrue(listed.any { it.id == IntegrationId.GoogleWorkspace && it.configured })
        assertTrue(listed.any { it.id == IntegrationId.Microsoft365 && !it.configured })
        Unit
    }
}
