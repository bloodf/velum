package dev.velum.app.platform

import dev.velum.core.calendar.CalendarEventSummary
import dev.velum.core.calendar.MacosCalendarDetail
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

class MacosDesktopFeaturesTest {
    @Test
    fun meetingDetector_publishesEnrichedMeetingAndHonorsDismissal(): Unit = runBlocking {
        var active = true
        val detector = MacosMeetingDetector(
            detectStatus = {
                if (active) MacosMeetingStatus(active = true, micActive = true, appName = "Zoom")
                else MacosMeetingStatus(active = false, micActive = false, appName = "")
            },
            calendarLookup = {
                MacosCalendarDetail(
                    event = CalendarEventSummary("Architecture Review", 1000L, 4000L),
                    attendees = listOf("Alice", "Bob"),
                )
            },
            nowMs = { 2000L },
        )
        val first = assertNotNull(detector.pollOnce())
        assertEquals("Zoom", first.appName)
        assertEquals("Architecture Review", first.suggestedTitle)
        assertEquals(listOf("Alice", "Bob"), first.attendees)

        detector.dismissCurrent()
        assertNull(detector.pollOnce(), "dismissed meeting should not re-prompt until call ends")

        active = false
        assertNull(detector.pollOnce())
        active = true
        assertNotNull(detector.pollOnce(), "new meeting after previous call ended should prompt again")
        Unit
    }

    @Test
    fun macosAudioNormalizer_decodesM4aViaAfconvertWhenOnMacOs(): Unit = runBlocking {
        val afconvert = File("/usr/bin/afconvert")
        if (!System.getProperty("os.name").orEmpty().contains("mac", ignoreCase = true) || !afconvert.canExecute()) {
            return@runBlocking
        }
        val tmpDir = Files.createTempDirectory("velum-afconvert-test").toFile()
        try {
            val wavSrc = File(tmpDir, "src.wav")
            val pcm = ByteArray(16_000 * 2) { (it and 0x7F).toByte() }
            wavSrc.writeBytes(pcm16MonoWavHeader(pcm.size.toLong(), 16_000) + pcm)
            val m4a = File(tmpDir, "sample.m4a")
            val enc = ProcessBuilder(
                afconvert.absolutePath, "-f", "m4af", "-d", "aac", wavSrc.absolutePath, m4a.absolutePath,
            ).start().waitFor()
            if (enc != 0 || !m4a.isFile) return@runBlocking

            val normalizer = AudioNormalizer(tmpDir)
            val normalized = normalizer.normalizeToWav(m4a.absolutePath, targetSampleRateHz = 16_000)
            assertEquals("audio/mp4", normalized.sourceMime)
            assertEquals(16_000, normalized.sampleRateHz)
            assertTrue(File(normalized.wavPath).length() > 44L)
            assertTrue(normalized.contentSha256.length == 64)
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
