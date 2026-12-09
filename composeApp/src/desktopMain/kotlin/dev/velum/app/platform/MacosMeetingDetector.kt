package dev.velum.app.platform

import dev.velum.core.calendar.MacosCalendarDetail
import dev.velum.core.calendar.MacosCalendarEventProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class DetectedMeeting(
    val appName: String,
    val suggestedTitle: String?,
    val attendees: List<String>,
    val detectedAtEpochMs: Long,
)

/**
 * Opt-in macOS call/meeting detector (#32).
 *
 * Polls [MacosNativeBridge.detectActiveMeeting] (running Zoom/Meet/Teams/Slack/FaceTime + active CoreAudio mic)
 * and enriches with EventKit calendar title + attendees via [MacosCalendarEventProvider].
 * Never auto-records without user opt-in; publishes [detected] for a non-intrusive prompt.
 */
class MacosMeetingDetector(
    private val detectStatus: () -> MacosMeetingStatus? = { MacosNativeBridge.detectActiveMeeting() },
    private val calendarLookup: suspend (Long) -> MacosCalendarDetail? = { ms ->
        MacosCalendarEventProvider().lookupWithAttendees(ms)
    },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val pollIntervalMs: Long = 10_000L,
) {
    private val _detected = MutableStateFlow<DetectedMeeting?>(null)
    val detected: StateFlow<DetectedMeeting?> = _detected.asStateFlow()

    private var pollJob: Job? = null
    private var dismissedApp: String? = null

    fun start(scope: CoroutineScope) {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                pollOnce()
                delay(pollIntervalMs)
            }
        }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
    }

    fun dismissCurrent() {
        dismissedApp = _detected.value?.appName
        _detected.value = null
    }

    suspend fun pollOnce(): DetectedMeeting? {
        val status = detectStatus()
        if (status == null || !status.active || status.appName.isBlank()) {
            dismissedApp = null
            _detected.value = null
            return null
        }
        if (dismissedApp == status.appName) return null
        val now = nowMs()
        val cal = runCatching { calendarLookup(now) }.getOrNull()
        val meeting = DetectedMeeting(
            appName = status.appName,
            suggestedTitle = cal?.event?.title,
            attendees = cal?.attendees.orEmpty(),
            detectedAtEpochMs = now,
        )
        _detected.value = meeting
        return meeting
    }
}
