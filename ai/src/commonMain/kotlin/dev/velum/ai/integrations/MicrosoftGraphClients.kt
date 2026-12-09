package dev.velum.ai.integrations

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Microsoft Outlook Calendar via Graph API: meeting enrichment + follow-up event creation (#55).
 */
class OutlookCalendarClient(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun findMatchingEvent(
        accessToken: String,
        startIsoUtc: String,
        endIsoUtc: String,
    ): EnrichedCalendarEvent? {
        val url = "https://graph.microsoft.com/v1.0/me/calendarView" +
            "?startDateTime=${encodeQuery(startIsoUtc)}&endDateTime=${encodeQuery(endIsoUtc)}"
        val resp = http.get(url) { header(HttpHeaders.Authorization, "Bearer $accessToken") }
        if (!resp.status.isSuccess()) return null
        val root = runCatching { json.parseToJsonElement(resp.bodyAsText()).jsonObject }.getOrNull() ?: return null
        val first = root["value"]?.jsonArray?.firstOrNull()?.jsonObject ?: return null
        val title = first["subject"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val organizer = first["organizer"]?.jsonObject?.get("emailAddress")?.jsonObject?.let { oa ->
            oa["name"]?.jsonPrimitive?.content ?: oa["address"]?.jsonPrimitive?.content
        }
        val attendees = first["attendees"]?.jsonArray?.mapNotNull { el ->
            val ea = el.jsonObject["emailAddress"]?.jsonObject ?: return@mapNotNull null
            ea["name"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                ?: ea["address"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        }.orEmpty()
        val teamsLink = first["onlineMeeting"]?.jsonObject?.get("joinUrl")?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        val desc = first["bodyPreview"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
        return EnrichedCalendarEvent(
            title = title,
            organizer = organizer,
            attendees = attendees,
            meetingLink = teamsLink,
            description = desc,
            source = "outlook_calendar",
        )
    }

    suspend fun createFollowUpEvent(
        accessToken: String,
        subject: String,
        bodyText: String,
        startIsoUtc: String,
        endIsoUtc: String,
        attendeeEmails: List<String> = emptyList(),
    ): String {
        val payload = buildJsonObject {
            put("subject", subject)
            put("body", buildJsonObject {
                put("contentType", "Text")
                put("content", bodyText)
            })
            put("start", buildJsonObject {
                put("dateTime", startIsoUtc)
                put("timeZone", "UTC")
            })
            put("end", buildJsonObject {
                put("dateTime", endIsoUtc)
                put("timeZone", "UTC")
            })
            if (attendeeEmails.isNotEmpty()) {
                put("attendees", buildJsonArray {
                    attendeeEmails.forEach { email ->
                        add(buildJsonObject {
                            put("emailAddress", buildJsonObject { put("address", email) })
                            put("type", "required")
                        })
                    }
                })
            }
        }.toString()
        val resp = http.post("https://graph.microsoft.com/v1.0/me/events") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
        check(resp.status.isSuccess()) { "Outlook create event failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["id"]?.jsonPrimitive?.content
            ?: error("Outlook event response missing id")
    }

    private fun encodeQuery(v: String): String = v.replace(":", "%3A").replace("+", "%2B")
}

data class OneDriveUploadResult(
    val itemId: String,
    val webUrl: String?,
    val bytesUploaded: Long,
)

/**
 * OneDrive exporter via Microsoft Graph (`Files.ReadWrite`, #56):
 * - Direct PUT for small artifacts
 * - Resumable upload session (`createUploadSession` + `nextExpectedRanges` recovery) for 1h+ audio.
 */
class OneDriveExporter(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun uploadSmallFile(
        accessToken: String,
        folderPath: String,
        filename: String,
        bytes: ByteArray,
    ): OneDriveUploadResult {
        val cleanPath = listOf(folderPath.trim('/'), filename.trim('/')).filter { it.isNotEmpty() }.joinToString("/")
        val resp = http.put("https://graph.microsoft.com/v1.0/me/drive/root:/$cleanPath:/content") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
        check(resp.status.isSuccess()) { "OneDrive upload failed (HTTP ${resp.status.value})" }
        val obj = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        return OneDriveUploadResult(
            itemId = obj["id"]?.jsonPrimitive?.content ?: error("OneDrive upload missing id"),
            webUrl = obj["webUrl"]?.jsonPrimitive?.content,
            bytesUploaded = bytes.size.toLong(),
        )
    }

    suspend fun resumableUploadAudio(
        accessToken: String,
        folderPath: String,
        filename: String,
        totalBytes: Long,
        chunkSizeBytes: Int = 320 * 1024,
        existingUploadUrl: String? = null,
        readChunk: (offset: Long, maxBytes: Int) -> ByteArray,
    ): OneDriveUploadResult {
        require(totalBytes > 0) { "totalBytes must be > 0" }
        val uploadUrl = existingUploadUrl ?: createUploadSession(accessToken, folderPath, filename)
        var offset = if (existingUploadUrl != null) queryNextOffset(uploadUrl) else 0L

        while (offset < totalBytes) {
            val chunk = readChunk(offset, minOf(chunkSizeBytes.toLong(), totalBytes - offset).toInt())
            require(chunk.isNotEmpty()) { "Unexpected empty OneDrive chunk at offset $offset" }
            val end = offset + chunk.size - 1
            val resp = http.put(uploadUrl) {
                header(HttpHeaders.ContentRange, "bytes $offset-$end/$totalBytes")
                contentType(ContentType.Application.OctetStream)
                setBody(chunk)
            }
            when {
                resp.status.value == 202 -> {
                    val obj = runCatching { json.parseToJsonElement(resp.bodyAsText()).jsonObject }.getOrNull()
                    offset = parseNextExpectedOffset(obj) ?: (end + 1)
                }
                resp.status.value == 200 || resp.status.value == 201 -> {
                    val obj = json.parseToJsonElement(resp.bodyAsText()).jsonObject
                    return OneDriveUploadResult(
                        itemId = obj["id"]?.jsonPrimitive?.content ?: error("OneDrive session completion missing id"),
                        webUrl = obj["webUrl"]?.jsonPrimitive?.content,
                        bytesUploaded = totalBytes,
                    )
                }
                resp.status.value >= 500 -> {
                    offset = queryNextOffset(uploadUrl)
                }
                else -> error("OneDrive upload chunk failed (HTTP ${resp.status.value})")
            }
        }
        error("OneDrive resumable upload exited without completion response")
    }

    private suspend fun createUploadSession(accessToken: String, folderPath: String, filename: String): String {
        val cleanPath = listOf(folderPath.trim('/'), filename.trim('/')).filter { it.isNotEmpty() }.joinToString("/")
        val resp = http.post("https://graph.microsoft.com/v1.0/me/drive/root:/$cleanPath:/createUploadSession") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody("""{"item":{"@microsoft.graph.conflictBehavior":"rename"}}""")
        }
        check(resp.status.isSuccess()) { "OneDrive createUploadSession failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["uploadUrl"]?.jsonPrimitive?.content
            ?: error("OneDrive upload session missing uploadUrl")
    }

    private suspend fun queryNextOffset(uploadUrl: String): Long {
        val resp = http.get(uploadUrl)
        if (!resp.status.isSuccess()) return 0L
        val obj = runCatching { json.parseToJsonElement(resp.bodyAsText()).jsonObject }.getOrNull() ?: return 0L
        return parseNextExpectedOffset(obj) ?: 0L
    }

    private fun parseNextExpectedOffset(obj: kotlinx.serialization.json.JsonObject?): Long? {
        val firstRange = obj?.get("nextExpectedRanges")?.jsonArray?.firstOrNull()?.jsonPrimitive?.content ?: return null
        return firstRange.substringBefore('-').trim().toLongOrNull()
    }
}

data class OneNoteSection(
    val id: String,
    val displayName: String,
)

/**
 * OneNote exporter via Microsoft Graph (`Notes.Create`, #57).
 */
class OneNoteExporter(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun markdownToOneNoteHtml(title: String, markdown: String): String = buildString {
        append("<!DOCTYPE html><html><head><title>").append(escape(title)).append("</title></head><body>")
        for (line in markdown.lines()) {
            val t = line.trim()
            when {
                t.startsWith("### ") -> append("<h3>").append(inline(t.removePrefix("### "))).append("</h3>")
                t.startsWith("## ") -> append("<h2>").append(inline(t.removePrefix("## "))).append("</h2>")
                t.startsWith("# ") -> append("<h1>").append(inline(t.removePrefix("# "))).append("</h1>")
                t.startsWith("- ") || t.startsWith("* ") -> append("<p>&bull; ").append(inline(t.drop(2))).append("</p>")
                t.isNotEmpty() -> append("<p>").append(inline(t)).append("</p>")
            }
        }
        append("</body></html>")
    }

    suspend fun listSections(accessToken: String): List<OneNoteSection> {
        val resp = http.get("https://graph.microsoft.com/v1.0/me/onenote/sections") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
        }
        check(resp.status.isSuccess()) { "OneNote listSections failed (HTTP ${resp.status.value})" }
        val root = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        return root["value"]?.jsonArray?.mapNotNull { el ->
            val o = el.jsonObject
            val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val name = o["displayName"]?.jsonPrimitive?.content ?: id
            OneNoteSection(id, name)
        }.orEmpty()
    }

    suspend fun createPage(accessToken: String, sectionId: String, title: String, markdown: String): String {
        val xhtml = markdownToOneNoteHtml(title, markdown)
        val resp = http.post("https://graph.microsoft.com/v1.0/me/onenote/sections/$sectionId/pages") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.parse("application/xhtml+xml"))
            setBody(xhtml)
        }
        check(resp.status.isSuccess()) { "OneNote createPage failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["id"]?.jsonPrimitive?.content
            ?: error("OneNote page response missing id")
    }

    private fun escape(s: String): String = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
    private fun inline(s: String): String = escape(s).replace(Regex("\\*\\*(.+?)\\*\\*"), "<b>$1</b>")
}

data class TeamsDestination(
    val id: String,
    val displayName: String,
    val teamId: String? = null,
)

/**
 * Microsoft Teams chat/channel poster via Graph (`ChatMessage.Send` / `ChannelMessage.Send`, #58).
 * Enforces explicit `userConfirmed = true` guard before posting any message.
 */
class TeamsPoster(
    private val http: HttpClient,
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun listChats(accessToken: String): List<TeamsDestination> {
        val resp = http.get("https://graph.microsoft.com/v1.0/me/chats") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
        }
        check(resp.status.isSuccess()) { "Teams listChats failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["value"]?.jsonArray?.mapNotNull { el ->
            val o = el.jsonObject
            val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val topic = o["topic"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() } ?: "Chat $id"
            TeamsDestination(id = id, displayName = topic)
        }.orEmpty()
    }

    suspend fun listChannels(accessToken: String, teamId: String): List<TeamsDestination> {
        val resp = http.get("https://graph.microsoft.com/v1.0/teams/$teamId/channels") {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
        }
        check(resp.status.isSuccess()) { "Teams listChannels failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["value"]?.jsonArray?.mapNotNull { el ->
            val o = el.jsonObject
            val id = o["id"]?.jsonPrimitive?.content ?: return@mapNotNull null
            val name = o["displayName"]?.jsonPrimitive?.content ?: id
            TeamsDestination(id = id, displayName = name, teamId = teamId)
        }.orEmpty()
    }

    suspend fun postToChat(
        accessToken: String,
        chatId: String,
        title: String,
        markdown: String,
        userConfirmed: Boolean,
    ): String {
        require(userConfirmed) { "User confirmation is required before posting to Microsoft Teams" }
        return postHtml("https://graph.microsoft.com/v1.0/chats/$chatId/messages", accessToken, title, markdown)
    }

    suspend fun postToChannel(
        accessToken: String,
        teamId: String,
        channelId: String,
        title: String,
        markdown: String,
        userConfirmed: Boolean,
    ): String {
        require(userConfirmed) { "User confirmation is required before posting to Microsoft Teams" }
        return postHtml("https://graph.microsoft.com/v1.0/teams/$teamId/channels/$channelId/messages", accessToken, title, markdown)
    }

    private suspend fun postHtml(url: String, accessToken: String, title: String, markdown: String): String {
        val html = "<h3>${title.replace("<", "&lt;")}</h3><p>${markdown.replace("<", "&lt;").replace("\n", "<br/>")}</p>"
        val payload = buildJsonObject {
            put("body", buildJsonObject {
                put("contentType", "html")
                put("content", html)
            })
        }.toString()
        val resp = http.post(url) {
            header(HttpHeaders.Authorization, "Bearer $accessToken")
            contentType(ContentType.Application.Json)
            setBody(payload)
        }
        check(resp.status.isSuccess()) { "Teams message post failed (HTTP ${resp.status.value})" }
        return json.parseToJsonElement(resp.bodyAsText()).jsonObject["id"]?.jsonPrimitive?.content
            ?: error("Teams message response missing id")
    }
}
