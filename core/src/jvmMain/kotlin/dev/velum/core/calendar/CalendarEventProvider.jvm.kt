package dev.velum.core.calendar

import dev.velum.core.security.MacosHelperLocator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * macOS EventKit calendar lookup via `velum-macos-helper calendar` (#32).
 * Falls back cleanly to [CalendarLookupResult.Unavailable] on non-macOS hosts or when helper is absent.
 */
class MacosCalendarEventProvider(
    private val execCalendar: (Long) -> String? = { aroundMs ->
        MacosHelperLocator.run(listOf("calendar", "--around-ms", aroundMs.toString()))
            ?.takeIf { it.exitCode == 0 }
            ?.stdout
            ?.decodeToString()
    },
) : CalendarEventProvider {
    private val json = Json { ignoreUnknownKeys = true }

    /** Returns active/upcoming calendar event summary plus attendee display names for speaker hints. */
    suspend fun lookupWithAttendees(aroundEpochMs: Long): MacosCalendarDetail? = withContext(Dispatchers.IO) {
        val raw = execCalendar(aroundEpochMs)?.trim()?.takeIf { it.isNotEmpty() } ?: return@withContext null
        runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val status = obj["status"]?.jsonPrimitive?.content.orEmpty()
            val found = obj["found"]?.jsonPrimitive?.booleanOrNull == true
            if (status != "authorized" || !found) return@runCatching null
            val title = obj["title"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (title.isEmpty()) return@runCatching null
            val startMs = obj["startMs"]?.jsonPrimitive?.longOrNull ?: aroundEpochMs
            val endMs = obj["endMs"]?.jsonPrimitive?.longOrNull ?: aroundEpochMs
            val attendees = obj["attendees"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.content.trim().takeIf(String::isNotEmpty) }
                .orEmpty()
            MacosCalendarDetail(
                event = CalendarEventSummary(title = title, beginEpochMs = startMs, endEpochMs = endMs),
                attendees = attendees,
            )
        }.getOrNull()
    }

    override suspend fun currentOrNextEvent(aroundEpochMs: Long): CalendarLookupResult = withContext(Dispatchers.IO) {
        val raw = execCalendar(aroundEpochMs)?.trim()
            ?: return@withContext CalendarLookupResult.Unavailable("macOS EventKit helper unavailable")
        runCatching {
            val obj = json.parseToJsonElement(raw).jsonObject
            val status = obj["status"]?.jsonPrimitive?.content.orEmpty()
            when {
                status != "authorized" -> CalendarLookupResult.PermissionDenied
                obj["found"]?.jsonPrimitive?.booleanOrNull != true -> CalendarLookupResult.Ok(null)
                else -> {
                    val title = obj["title"]?.jsonPrimitive?.content?.trim().orEmpty()
                    if (title.isEmpty()) {
                        CalendarLookupResult.Ok(null)
                    } else {
                        CalendarLookupResult.Ok(
                            CalendarEventSummary(
                                title = title,
                                beginEpochMs = obj["startMs"]?.jsonPrimitive?.longOrNull ?: aroundEpochMs,
                                endEpochMs = obj["endMs"]?.jsonPrimitive?.longOrNull ?: aroundEpochMs,
                            ),
                        )
                    }
                }
            }
        }.getOrElse { CalendarLookupResult.Unavailable("Unable to parse EventKit response") }
    }
}

data class MacosCalendarDetail(
    val event: CalendarEventSummary,
    val attendees: List<String>,
)

actual fun createCalendarEventProvider(): CalendarEventProvider = MacosCalendarEventProvider()
