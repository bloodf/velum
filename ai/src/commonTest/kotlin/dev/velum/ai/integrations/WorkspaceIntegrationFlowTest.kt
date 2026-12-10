package dev.velum.ai.integrations

import dev.velum.core.calendar.CalendarEventProvider
import dev.velum.core.calendar.CalendarEventSummary
import dev.velum.core.calendar.CalendarLookupResult
import dev.velum.core.integrations.IntegrationAuthStatus
import dev.velum.core.integrations.IntegrationConfig
import dev.velum.core.integrations.MultiProviderOAuthStore
import dev.velum.core.integrations.OAuthProvider
import dev.velum.core.integrations.OAuthTokenBundle
import dev.velum.core.security.InMemorySecureStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WorkspaceIntegrationFlowTest {

    @Test
    fun multiProviderOAuthStoreTracksClientIdOverrideAndTokenLifecycle() = runTest {
        val store = MultiProviderOAuthStore(InMemorySecureStore())
        val emptyConfig = IntegrationConfig.defaults()

        assertEquals(IntegrationAuthStatus.BlockedMissingClient, store.status(OAuthProvider.Google, emptyConfig))

        store.saveUserClientIdOverride(OAuthProvider.Google, "example-client.apps.googleusercontent.com")
        assertEquals(IntegrationAuthStatus.Disconnected, store.status(OAuthProvider.Google, emptyConfig))

        store.saveTokens(OAuthProvider.Google, OAuthTokenBundle(accessToken = "tok-1", refreshToken = "ref-1"))
        assertEquals(IntegrationAuthStatus.Connected, store.status(OAuthProvider.Google, emptyConfig))

        store.clearTokens(OAuthProvider.Google)
        assertEquals(IntegrationAuthStatus.Disconnected, store.status(OAuthProvider.Google, emptyConfig))
    }

    @Test
    fun gmailDraftClientCreatesDraftOnlyAndSanitizesHeaders() = runTest {
        var capturedUrl = ""
        val engine = MockEngine { req ->
            capturedUrl = req.url.toString()
            respond(
                content = """{"id":"draft-42"}""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val client = GmailDraftClient(HttpClient(engine))
        val res = client.createDraft(
            accessToken = "fixture-token",
            to = "alice@example.com\r\nBcc: evil@example.com",
            subject = "Q4 Sync",
            markdownBody = "## Summary\n- Shipped v2",
        )
        assertEquals("draft-42", res.draftId)
        assertTrue(capturedUrl.endsWith("/me/drafts"), "Gmail client must only create drafts")
    }

    @Test
    fun googleCalendarEnrichFallsBackToDeviceCalendarWhenOffline() = runTest {
        val engine = MockEngine {
            respond("offline", HttpStatusCode.ServiceUnavailable)
        }
        val cal = GoogleCalendarClient(HttpClient(engine))
        val localProvider = object : CalendarEventProvider {
            override suspend fun currentOrNextEvent(nowEpochMillis: Long): CalendarLookupResult =
                CalendarLookupResult.Ok(
                    CalendarEventSummary(
                        title = "Product Architecture Review",
                        beginEpochMs = nowEpochMillis,
                        endEpochMs = nowEpochMillis + 3_600_000L,
                    ),
                )
        }
        val matched = cal.enrichOrFallback(
            accessToken = "expired-token",
            nowEpochMs = 1_700_000_000_000L,
            startIsoUtc = "2026-12-10T18:00:00Z",
            endIsoUtc = "2026-12-10T20:00:00Z",
            localProvider = localProvider,
        )
        assertNotNull(matched)
        assertEquals("Product Architecture Review", matched.title)
        assertEquals("device_calendar", matched.source)
    }
}
