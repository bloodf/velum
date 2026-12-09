package dev.velum.ai.integrations

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MicrosoftGraphClientsTest {

    @Test
    fun outlookOneDriveOneNoteAndTeams_workEndToEndOverGraph(): Unit = runBlocking {
        var oneDriveAttempts = 0
        val engine = MockEngine { req ->
            val url = req.url.toString()
            when {
                url.contains("/me/calendarView") -> respond(
                    """{
                      "value": [{
                        "subject": "Architecture Sync",
                        "organizer": {"emailAddress": {"name": "Carol", "address": "carol@example.com"}},
                        "attendees": [{"emailAddress": {"name": "Dave", "address": "dave@example.com"}}],
                        "onlineMeeting": {"joinUrl": "https://teams.microsoft.com/l/meetup-join/123"},
                        "bodyPreview": "Discuss KMP architecture"
                      }]
                    }""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
                url.endsWith("/me/events") -> respond("""{"id":"evt-99"}""", HttpStatusCode.Created)
                url.contains("createUploadSession") -> respond(
                    """{"uploadUrl":"https://onedrive.upload.example.com/u1"}""",
                    HttpStatusCode.OK,
                )
                url == "https://onedrive.upload.example.com/u1" && req.method == HttpMethod.Get -> respond(
                    """{"nextExpectedRanges":["100-199"]}""",
                    HttpStatusCode.OK,
                )
                url == "https://onedrive.upload.example.com/u1" && req.method == HttpMethod.Put -> {
                    oneDriveAttempts++
                    when (oneDriveAttempts) {
                        1 -> respond("""{"nextExpectedRanges":["100-199"]}""", HttpStatusCode.Accepted)
                        2 -> respond("network hiccup", HttpStatusCode.ServiceUnavailable)
                        else -> respond("""{"id":"od-item-7","webUrl":"https://onedrive.example.com/od-item-7"}""", HttpStatusCode.Created)
                    }
                }
                url.endsWith("/me/onenote/sections") -> respond(
                    """{"value":[{"id":"sec-1","displayName":"Meetings"}]}""",
                    HttpStatusCode.OK,
                )
                url.endsWith("/me/onenote/sections/sec-1/pages") -> respond("""{"id":"page-5"}""", HttpStatusCode.Created)
                url.endsWith("/me/chats") -> respond("""{"value":[{"id":"chat-1","topic":"Core Team"}]}""", HttpStatusCode.OK)
                url.endsWith("/chats/chat-1/messages") -> respond("""{"id":"msg-10"}""", HttpStatusCode.Created)
                else -> respond("unexpected $url", HttpStatusCode.BadRequest)
            }
        }
        val http = HttpClient(engine)

        // 1. Outlook Calendar enrichment + follow-up event (#55)
        val outlook = OutlookCalendarClient(http)
        val ev = assertNotNull(outlook.findMatchingEvent("tok", "2026-01-01T10:00:00Z", "2026-01-01T11:00:00Z"))
        assertEquals("Architecture Sync", ev.title)
        assertEquals("https://teams.microsoft.com/l/meetup-join/123", ev.meetingLink)
        assertEquals(listOf("Dave"), ev.attendees)
        val followUpId = outlook.createFollowUpEvent(
            "tok", "Follow-up", "Review action items", "2026-01-02T10:00:00Z", "2026-01-02T10:30:00Z", listOf("dave@example.com"),
        )
        assertEquals("evt-99", followUpId)

        // 2. OneDrive resumable upload surviving 503 + nextExpectedRanges recovery (#56)
        val oneDrive = OneDriveExporter(http)
        val data = ByteArray(200) { (it * 3).toByte() }
        val uploaded = oneDrive.resumableUploadAudio(
            accessToken = "tok",
            folderPath = "Velum",
            filename = "call.wav",
            totalBytes = data.size.toLong(),
            chunkSizeBytes = 100,
        ) { off, max -> data.copyOfRange(off.toInt(), minOf(data.size, off.toInt() + max)) }
        assertEquals("od-item-7", uploaded.itemId)

        // 3. OneNote sections + XHTML page (#57)
        val oneNote = OneNoteExporter(http)
        val sections = oneNote.listSections("tok")
        assertEquals("sec-1", sections.single().id)
        val pageId = oneNote.createPage("tok", "sec-1", "Arch Sync", "## Summary\n- **Agreed** on KMP")
        assertEquals("page-5", pageId)

        // 4. Microsoft Teams confirmation guard + post (#58)
        val teams = TeamsPoster(http)
        val chats = teams.listChats("tok")
        assertEquals("chat-1", chats.single().id)
        assertFailsWith<IllegalArgumentException> {
            teams.postToChat("tok", "chat-1", "Summary", "Done", userConfirmed = false)
        }
        val msgId = teams.postToChat("tok", "chat-1", "Summary", "Done", userConfirmed = true)
        assertEquals("msg-10", msgId)
        assertTrue(msgId.isNotEmpty())
        Unit
    }
}
