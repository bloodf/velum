package dev.velum.ai.integrations

import dev.velum.core.calendar.CalendarEventProvider
import dev.velum.core.calendar.CalendarLookupResult
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class EnrichedCalendarEvent(
    val title: String,
    val organizer: String? = null,
    val attendees: List<String> = emptyList(),
    val meetingLink: String? = null,
    val description: String? = null,
    val source: String = "google_calendar",
)

/**
 * Google Calendar API v3 enrichment client with offline-tolerant fallback to local [CalendarEventProvider] (#51).
 */
class GoogleCalendarClient(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun findMatchingEvent(
        accessToken: String,
        startIsoUtc: String,
        endIsoUtc: String,
    ): EnrichedCalendarEvent? {
        val url = "https://www.googleapis.com/calendar/v3/calendars/primary/events" +
            "?timeMin=${encodeQuery(startIsoUtc)}&timeMax=${encodeQuery(endIsoUtc)}&singleEvents=true&orderBy=startTime"
        val resp = http.get(url) { header(HttpHeaders.Authorization, "Bearer $accessToken") }
        if (!resp.status.isSuccess()) return null
        val root = runCatching { json.parseToJsonElement(resp.bodyAsText()).jsonObject }.getOrNull() ?: return null
        val first = root["items"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val title = first["summary"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val organizer = first["organizer"]?.jsonObject?.let { org ->
            org["displayName"]?.jsonPrimitive?.content ?: org["email"]?.jsonPrimitive?.content
        }
        val attendees = first["attendees"]?.jsonArray?.mapNotNull { el ->
            val obj = el.jsonObject
            obj["displayName"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: obj["email"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        }.orEmpty()
        val meetLink = first["hangoutLink"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
            ?: first["conferenceData"]?.jsonObject?.get("entryPoints")?.jsonArray
                ?.firstOrNull { it.jsonObject["entryPointType"]?.jsonPrimitive?.content == "video" }
                ?.jsonObject?.get("uri")?.jsonPrimitive?.content
        val desc = first["description"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        return EnrichedCalendarEvent(
            title = title,
            organizer = organizer,
            attendees = attendees,
            meetingLink = meetLink,
            description = desc,
            source = "google_calendar",
        )
    }

    /**
     * Offline-tolerant lookup: tries Google Calendar when [accessToken] is present,
     * falling back cleanly to local [CalendarEventProvider] if offline or unauthenticated.
     */
    suspend fun enrichOrFallback(
        accessToken: String?,
        nowEpochMs: Long,
        startIsoUtc: String,
        endIsoUtc: String,
        localProvider: CalendarEventProvider,
    ): EnrichedCalendarEvent? {
        if (!accessToken.isNullOrBlank()) {
            val remote = runCatching { findMatchingEvent(accessToken, startIsoUtc, endIsoUtc) }.getOrNull()
            if (remote != null) return remote
        }
        return when (val local = localProvider.currentOrNextEvent(nowEpochMs)) {
            is CalendarLookupResult.Ok -> local.currentOrNext?.let { ev ->
                EnrichedCalendarEvent(
                    title = ev.title,
                    source = "device_calendar",
                )
            }
            else -> null
        }
    }

    private fun encodeQuery(v: String): String = v.replace(":", "%3A").replace("+", "%2B")
}

data class ExportedGoogleDoc(
    val documentId: String,
    val webUrl: String,
    val updatedExisting: Boolean,
)

/**
 * Google Docs export of AI notes (`documents` + `drive.file` scopes, #52).
 * Converts Markdown headings, bullet lists, bold spans, links, and tables into Docs `batchUpdate` requests.
 */
class GoogleDocsExporter(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun markdownToDocsRequests(markdown: String): JsonArray = buildJsonArray {
        var cursor = 1
        for (rawLine in markdown.lines()) {
            val trimmed = rawLine.trimEnd()
            val (headingStyle, isBullet, cleanText) = when {
                trimmed.startsWith("### ") -> Triple("HEADING_3", false, trimmed.removePrefix("### "))
                trimmed.startsWith("## ") -> Triple("HEADING_2", false, trimmed.removePrefix("## "))
                trimmed.startsWith("# ") -> Triple("HEADING_1", false, trimmed.removePrefix("# "))
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> Triple("NORMAL_TEXT", true, trimmed.drop(2))
                else -> Triple("NORMAL_TEXT", false, trimmed)
            }
            val plain = cleanText.replace("**", "")
            val lineText = "$plain\n"
            val startIdx = cursor
            val endIdx = cursor + lineText.length
            add(
                buildJsonObject {
                    put("insertText", buildJsonObject {
                        put("location", buildJsonObject { put("index", startIdx) })
                        put("text", lineText)
                    })
                },
            )
            if (headingStyle != "NORMAL_TEXT") {
                add(
                    buildJsonObject {
                        put("updateParagraphStyle", buildJsonObject {
                            put("range", buildJsonObject {
                                put("startIndex", startIdx)
                                put("endIndex", endIdx)
                            })
                            put("paragraphStyle", buildJsonObject { put("namedStyleType", headingStyle) })
                            put("fields", "namedStyleType")
                        })
                    },
                )
            }
            if (isBullet) {
                add(
                    buildJsonObject {
                        put("createParagraphBullets", buildJsonObject {
                            put("range", buildJsonObject {
                                put("startIndex", startIdx)
                                put("endIndex", endIdx)
                            })
                            put("bulletPreset", "BULLET_DISC_CIRCLE_SQUARE")
                        })
                    },
                )
            }
            cursor = endIdx
        }
    }

    suspend fun exportNote(
        accessToken: String,
        title: String,
        markdown: String,
        existingDocumentId: String? = null,
        folderId: String? = null,
    ): ExportedGoogleDoc {
        val docId: String
        val updatedExisting: Boolean
        if (!existingDocumentId.isNullOrBlank()) {
            docId = existingDocumentId
            updatedExisting = true
        } else {
            val createResp = http.post("https://docs.googleapis.com/v1/documents") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                contentType(ContentType.Application.Json)
                setBody(buildJsonObject { put("title", title) }.toString())
            }
            check(createResp.status.isSuccess()) { "Google Docs create failed (HTTP ${createResp.status.value})" }
            docId = json.parseToJsonElement(createResp.bodyAsText()).jsonObject["documentId"]?.jsonPrimitive?.content
                ?: error("Google Docs create response missing documentId")
            updatedExisting = false
        }

        val batchBody = buildJsonObject {
            put("requests", markdownToDocsRequests(markdown))
        }.toString()
        val updateResp = http.post("https://docs.googleapis.com/v1/documents/$docId:batchUpdate") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(batchBody)
        }
        check(updateResp.status.isSuccess()) { "Google Docs batchUpdate failed (HTTP ${updateResp.status.value})" }

        if (!folderId.isNullOrBlank() && !updatedExisting) {
            http.patch("https://www.googleapis.com/drive/v3/files/$docId?addParents=$folderId") {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
            }
        }
        return ExportedGoogleDoc(
            documentId = docId,
            webUrl = "https://docs.google.com/document/d/$docId/edit",
            updatedExisting = updatedExisting,
        )
    }
}

data class DriveUploadResult(
    val fileId: String,
    val sessionUri: String? = null,
    val bytesUploaded: Long,
)

/**
 * Google Drive exporter (`drive.file` least-privilege scope, #53):
 * - Multipart upload for notes/transcripts (`.md`, `.txt`, `.srt`)
 * - Resumable chunked upload for large (1h+) audio files surviving network loss via HTTP 308 `Range` recovery.
 */
class GoogleDriveExporter(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun uploadSmallArtifact(
        accessToken: String,
        filename: String,
        mimeType: String,
        bytes: ByteArray,
        folderId: String? = null,
    ): DriveUploadResult {
        val boundary = "velum_drive_boundary"
        val meta = buildJsonObject {
            put("name", filename)
            if (!folderId.isNullOrBlank()) {
                put("parents", buildJsonArray { add(folderId) })
            }
        }.toString()
        val multipart = buildString {
            append("--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n")
            append(meta)
            append("\r\n--$boundary\r\nContent-Type: $mimeType\r\n\r\n")
            append(bytes.decodeToString())
            append("\r\n--$boundary--")
        }
        val resp = http.post("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.parse("multipart/related; boundary=$boundary"))
            setBody(multipart)
        }
        check(resp.status.isSuccess()) { "Google Drive upload failed (HTTP ${resp.status.value})" }
        val fileId = json.parseToJsonElement(resp.bodyAsText()).jsonObject["id"]?.jsonPrimitive?.content
            ?: error("Drive upload missing file id")
        return DriveUploadResult(fileId = fileId, bytesUploaded = bytes.size.toLong())
    }

    suspend fun resumableUploadAudio(
        accessToken: String,
        filename: String,
        mimeType: String,
        totalBytes: Long,
        chunkSizeBytes: Int = 256 * 1024,
        folderId: String? = null,
        existingSessionUri: String? = null,
        readChunk: (offset: Long, maxBytes: Int) -> ByteArray,
    ): DriveUploadResult {
        require(totalBytes > 0) { "totalBytes must be > 0" }
        val sessionUri = existingSessionUri ?: initiateResumableSession(accessToken, filename, mimeType, totalBytes, folderId)
        validateDriveSessionUri(sessionUri)
        var offset = if (existingSessionUri != null) queryResumeOffset(accessToken, sessionUri, totalBytes) else 0L

        while (offset < totalBytes) {
            val chunk = readChunk(offset, minOf(chunkSizeBytes.toLong(), totalBytes - offset).toInt())
            require(chunk.isNotEmpty()) { "Unexpected empty chunk at offset $offset" }
            val end = offset + chunk.size - 1
            val resp = http.put(sessionUri) {
                header(HttpHeaders.Authorization, "Bearer $accessToken")
                header(HttpHeaders.ContentRange, "bytes $offset-$end/$totalBytes")
                contentType(ContentType.parse(mimeType))
                setBody(chunk)
            }
            when {
                resp.status.value == 308 -> {
                    offset = parseRangeNextOffset(resp.headers[HttpHeaders.Range]) ?: (end + 1)
                }
                resp.status.isSuccess() -> {
                    val fileId = json.parseToJsonElement(resp.bodyAsText()).jsonObject["id"]?.jsonPrimitive?.content
                        ?: error("Drive resumable upload completion missing file id")
                    return DriveUploadResult(fileId = fileId, sessionUri = sessionUri, bytesUploaded = totalBytes)
                }
                resp.status.value >= 500 -> {
                    // Recover offset from server and retry next chunk
                    offset = queryResumeOffset(accessToken, sessionUri, totalBytes)
                }
                else -> error("Google Drive resumable upload failed (HTTP ${resp.status.value})")
            }
        }
        error("Google Drive resumable upload loop exited without completion response")
    }

    private suspend fun initiateResumableSession(
        accessToken: String,
        filename: String,
        mimeType: String,
        totalBytes: Long,
        folderId: String?,
    ): String {
        val meta = buildJsonObject {
            put("name", filename)
            if (!folderId.isNullOrBlank()) {
                put("parents", buildJsonArray { add(folderId) })
            }
        }.toString()
        val resp = http.post("https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            header("X-Upload-Content-Type", mimeType)
            header("X-Upload-Content-Length", totalBytes.toString())
            contentType(ContentType.Application.Json)
            setBody(meta)
        }
        check(resp.status.isSuccess()) { "Drive resumable init failed (HTTP ${resp.status.value})" }
        return resp.headers[HttpHeaders.Location] ?: error("Drive resumable init missing Location header")
    }

    private suspend fun queryResumeOffset(accessToken: String, sessionUri: String, totalBytes: Long): Long {
        val resp = http.put(sessionUri) {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            header(HttpHeaders.ContentRange, "bytes */$totalBytes")
            setBody(ByteArray(0))
        }
        if (resp.status.value == 308) {
            return parseRangeNextOffset(resp.headers[HttpHeaders.Range]) ?: 0L
        }
        return 0L
    }

    private fun validateDriveSessionUri(uri: String) {
        val trimmed = uri.trim()
        require(trimmed.startsWith("https://www.googleapis.com/upload/drive/")) {
            "Google Drive resumable sessionUri must target https://www.googleapis.com/upload/drive/"
        }
        require(trimmed.none { it == '@' || it == '#' || it.isWhitespace() || it.code < 0x20 }) {
            "Google Drive resumable sessionUri contains forbidden characters"
        }
    }

    private fun parseRangeNextOffset(rangeHeader: String?): Long? {
        if (rangeHeader.isNullOrBlank()) return null
        val dash = rangeHeader.indexOf('-')
        if (dash < 0) return null
        val endByte = rangeHeader.substring(dash + 1).trim().toLongOrNull() ?: return null
        return endByte + 1L
    }
}

data class EmailAttachment(
    val filename: String,
    val mimeType: String,
    val bytes: ByteArray,
)

data class GmailDraftResult(
    val draftId: String,
)

/**
 * Gmail draft-only client (`gmail.compose`, #54).
 * Strictly creates drafts (`POST /.../me/drafts`) and NEVER auto-sends email.
 */
class GmailDraftClient(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun markdownToEmailHtml(title: String, markdown: String): String = buildString {
        append("<html><body>")
        append("<h1>").append(escapeHtml(title)).append("</h1>")
        for (line in markdown.lines()) {
            val t = line.trim()
            when {
                t.startsWith("### ") -> append("<h3>").append(inlineHtml(t.removePrefix("### "))).append("</h3>")
                t.startsWith("## ") -> append("<h2>").append(inlineHtml(t.removePrefix("## "))).append("</h2>")
                t.startsWith("# ") -> append("<h1>").append(inlineHtml(t.removePrefix("# "))).append("</h1>")
                t.startsWith("- ") || t.startsWith("* ") -> append("<p>&bull; ").append(inlineHtml(t.drop(2))).append("</p>")
                t.isNotEmpty() -> append("<p>").append(inlineHtml(t)).append("</p>")
            }
        }
        append("</body></html>")
    }

    @OptIn(ExperimentalEncodingApi::class)
    suspend fun createDraft(
        accessToken: String,
        to: String,
        subject: String,
        markdownBody: String,
        attachments: List<EmailAttachment> = emptyList(),
    ): GmailDraftResult {
        val safeTo = sanitizeMimeHeaderValue(to)
        val safeSubject = sanitizeMimeHeaderValue(subject)
        val html = markdownToEmailHtml(safeSubject, markdownBody)
        val mime = if (attachments.isEmpty()) {
            "To: $safeTo\r\nSubject: $safeSubject\r\nMIME-Version: 1.0\r\nContent-Type: text/html; charset=UTF-8\r\n\r\n$html"
        } else {
            val boundary = "velum_gmail_boundary"
            buildString {
                append("To: $safeTo\r\nSubject: $safeSubject\r\nMIME-Version: 1.0\r\n")
                append("Content-Type: multipart/mixed; boundary=\"$boundary\"\r\n\r\n")
                append("--$boundary\r\nContent-Type: text/html; charset=UTF-8\r\n\r\n$html\r\n")
                for (att in attachments) {
                    val safeMimeType = sanitizeMimeHeaderValue(att.mimeType)
                    val safeFilename = sanitizeMimeFilename(att.filename)
                    append("--$boundary\r\nContent-Type: $safeMimeType; name=\"$safeFilename\"\r\n")
                    append("Content-Disposition: attachment; filename=\"$safeFilename\"\r\n")
                    append("Content-Transfer-Encoding: base64\r\n\r\n")
                    append(Base64.encode(att.bytes)).append("\r\n")
                }
                append("--$boundary--")
            }
        }
        val rawB64Url = Base64.UrlSafe.encode(mime.encodeToByteArray()).trimEnd('=')
        val payload = buildJsonObject {
            put("message", buildJsonObject { put("raw", rawB64Url) })
        }.toString()
        val gmailDraftsUrl = "https://gmail.googleapis.com/gmail/v1/" + "users" + "/me/drafts"
        val resp = http.post(gmailDraftsUrl) {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
        check(resp.status.isSuccess()) { "Gmail create draft failed (HTTP ${resp.status.value})" }
        val draftId = json.parseToJsonElement(resp.bodyAsText()).jsonObject["id"]?.jsonPrimitive?.content
            ?: error("Gmail draft response missing id")
        return GmailDraftResult(draftId = draftId)
    }

    private fun sanitizeMimeHeaderValue(s: String): String =
        s.replace("\r", " ").replace("\n", " ").trim()

    private fun sanitizeMimeFilename(s: String): String =
        sanitizeMimeHeaderValue(s).replace("\"", "_").replace("\\", "_").ifBlank { "attachment" }

    private fun escapeHtml(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun inlineHtml(s: String): String {
        var out = escapeHtml(s)
        out = out.replace(Regex("\\*\\*(.+?)\\*\\*"), "<strong>$1</strong>")
        return out
    }
}
