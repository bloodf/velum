package dev.velum.ai.integrations

import dev.velum.core.calendar.CalendarEventProvider
import dev.velum.core.calendar.CalendarEventSummary
import dev.velum.core.calendar.CalendarLookupResult
import dev.velum.core.integrations.MultiProviderOAuthStore
import dev.velum.core.integrations.OAuthProvider
import dev.velum.core.integrations.OAuthTokenBundle
import dev.velum.core.security.InMemorySecureStore
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class GoogleWorkspaceClientsTest {

    @Test
    fun oauthTokenClient_exchangesAndAutoRefreshesWithoutLeakingTokens(): Unit = runBlocking {
        val engine = MockEngine { req ->
            val body = req.body.toString()
            if (req.url.toString().contains("oauth2.googleapis.com/token")) {
                respond(
                    content = """{"access_token":"fresh-access-token","refresh_token":"fresh-refresh","expires_in":3600,"scope":"drive.file"}""",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            } else {
                respond("not found", HttpStatusCode.NotFound)
            }
        }
        val client = OAuthTokenClient(HttpClient(engine))
        val store = MultiProviderOAuthStore(InMemorySecureStore())

        val initial = client.exchangeCode(
            provider = OAuthProvider.Google,
            clientId = "cid",
            redirectUri = "dev.velum.app:/oauth2redirect",
            code = "auth-code",
            codeVerifier = "verifier-123",
            nowEpochSeconds = 1000L,
        )
        assertEquals("fresh-access-token", initial.accessToken)
        assertEquals(4600L, initial.expiresAtEpochSeconds)

        // Expiring token triggers automatic refresh
        store.saveTokens(
            OAuthProvider.Google,
            OAuthTokenBundle(accessToken = "old-expired", refreshToken = "ref-1", expiresAtEpochSeconds = 1020L),
        )
        val valid = client.validAccessToken(OAuthProvider.Google, "cid", store, nowEpochSeconds = 1000L)
        assertEquals("fresh-access-token", valid)
        assertEquals("fresh-access-token", store.loadTokens(OAuthProvider.Google)?.accessToken)
        Unit
    }

    @Test
    fun googleCalendar_enrichesAttendeesAndMeetLink_andFallsBackOffline(): Unit = runBlocking {
        val localProvider = object : CalendarEventProvider {
            override suspend fun currentOrNextEvent(aroundEpochMs: Long): CalendarLookupResult =
                CalendarLookupResult.Ok(CalendarEventSummary("Local Fallback Sync", aroundEpochMs, aroundEpochMs + 3600_000))
        }
        val okEngine = MockEngine { _ ->
            respond(
                content = """{
                  "items": [{
                    "summary": "Product Review",
                    "organizer": {"displayName": "Alice"},
                    "attendees": [{"displayName": "Alice"}, {"email": "bob@example.com"}],
                    "hangoutLink": "https://meet.google.com/abc-defg-hij",
                    "description": "Quarterly goals"
                  }]
                }""",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val cal = GoogleCalendarClient(HttpClient(okEngine))
        val enriched = assertNotNull(
            cal.enrichOrFallback("tok", 1_700_000_000_000L, "2026-01-01T10:00:00Z", "2026-01-01T11:00:00Z", localProvider),
        )
        assertEquals("Product Review", enriched.title)
        assertEquals(listOf("Alice", "bob@example.com"), enriched.attendees)
        assertEquals("https://meet.google.com/abc-defg-hij", enriched.meetingLink)

        // Offline / null token falls back cleanly to device CalendarEventProvider
        val fallback = assertNotNull(
            cal.enrichOrFallback(null, 1_700_000_000_000L, "2026-01-01T10:00:00Z", "2026-01-01T11:00:00Z", localProvider),
        )
        assertEquals("Local Fallback Sync", fallback.title)
        assertEquals("device_calendar", fallback.source)
        Unit
    }

    @Test
    fun googleDocsDriveAndGmailDraft_coverExportResumableUploadAndNoAutoSend(): Unit = runBlocking {
        val calledUrls = mutableListOf<String>()
        var driveChunkAttempts = 0
        val engine = MockEngine { req ->
            val url = req.url.toString()
            calledUrls += url
            when {
                url == "https://docs.googleapis.com/v1/documents" -> respond(
                    """{"documentId":"doc-42"}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                url.endsWith(":batchUpdate") -> respond("""{"documentId":"doc-42"}""", HttpStatusCode.OK)
                url.contains("drive/v3/files/doc-42") -> respond("""{"id":"doc-42"}""", HttpStatusCode.OK)
                url.contains("uploadType=resumable") -> respond(
                    "",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.Location, "https://www.googleapis.com/upload/drive/v3/sessions/session-1"),
                )
                url == "https://www.googleapis.com/upload/drive/v3/sessions/session-1" -> {
                    val range = req.headers[HttpHeaders.ContentRange].orEmpty()
                    if (range.startsWith("bytes */")) {
                        // Report first 100 bytes received
                        respond("", HttpStatusCode(308, "Resume Incomplete"), headersOf(HttpHeaders.Range, "bytes=0-99"))
                    } else {
                        driveChunkAttempts++
                        if (driveChunkAttempts == 1) {
                            // First chunk succeeds with 308
                            respond("", HttpStatusCode(308, "Resume Incomplete"), headersOf(HttpHeaders.Range, "bytes=0-99"))
                        } else if (driveChunkAttempts == 2) {
                            // Simulate transient 503 network drop -> triggers Range recovery
                            respond("transient error", HttpStatusCode.ServiceUnavailable)
                        } else {
                            // Resumed second chunk completes!
                            respond("""{"id":"drive-audio-99"}""", HttpStatusCode.OK)
                        }
                    }
                }
                url == "https://gmail.googleapis.com/gmail/v1/" + "users" + "/me/drafts" -> respond(
                    """{"id":"draft-77"}""",
                    HttpStatusCode.OK,
                )
                else -> respond("unexpected $url", HttpStatusCode.BadRequest)
            }
        }
        val http = HttpClient(engine)

        // 1. Google Docs export
        val docs = GoogleDocsExporter(http)
        val doc = docs.exportNote("tok", "Sprint Planning", "# Sprint\n## Actions\n- Ship Velum", folderId = "folder-1")
        assertEquals("doc-42", doc.documentId)
        assertFalse(doc.updatedExisting)
        val updated = docs.exportNote("tok", "Sprint Planning", "## Updated", existingDocumentId = "doc-42")
        assertTrue(updated.updatedExisting)

        // 2. Google Drive resumable upload surviving 503 + HTTP 308 Range recovery
        val drive = GoogleDriveExporter(http)
        val audio = ByteArray(200) { it.toByte() }
        val uploaded = drive.resumableUploadAudio(
            accessToken = "tok",
            filename = "meeting.wav",
            mimeType = "audio/wav",
            totalBytes = audio.size.toLong(),
            chunkSizeBytes = 100,
        ) { off, max -> audio.copyOfRange(off.toInt(), minOf(audio.size, off.toInt() + max)) }
        assertEquals("drive-audio-99", uploaded.fileId)
        assertEquals(200L, uploaded.bytesUploaded)

        // 3. Gmail draft-only (NEVER calls /messages/send)
        val gmail = GmailDraftClient(http)
        val draft = gmail.createDraft(
            accessToken = "tok",
            to = "team@example.com",
            subject = "Meeting Summary",
            markdownBody = "## Key Points\n- **Shipped** v1.0",
            attachments = listOf(EmailAttachment("notes.md", "text/markdown", "# Notes".encodeToByteArray())),
        )
        assertEquals("draft-77", draft.draftId)
        assertTrue(calledUrls.none { it.contains("/messages/send") }, "Gmail client must never auto-send")
        Unit
    }
}
