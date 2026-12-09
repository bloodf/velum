package dev.velum.ai.pipeline

import dev.velum.ai.engine.DiarizationResult
import dev.velum.ai.engine.SpeakerSpan
import dev.velum.ai.engine.TranscriptSegment
import dev.velum.ai.engine.TranscriptionResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DualChannelMeetingPipelineTest {
    @Test
    fun splitStereoPcm16_separatesMicAndRemoteChannelsExactly() {
        // 2 frames: Frame0 (L=1000, R=-2000), Frame1 (L=3000, R=-4000)
        val stereo = byteArrayOf(
            0xE8.toByte(), 0x03, 0x30, 0xF8.toByte(),
            0xB8.toByte(), 0x0B, 0x60, 0xF0.toByte(),
        )
        val split = DualChannelMeetingPipeline.splitStereoPcm16(stereo)
        assertEquals(4, split.micPcm.size)
        assertEquals(4, split.remotePcm.size)
        assertTrue(DualChannelMeetingPipeline.hasSpeechEnergy(split.micPcm))
        assertTrue(DualChannelMeetingPipeline.hasSpeechEnergy(split.remotePcm))
        assertFalse(DualChannelMeetingPipeline.hasSpeechEnergy(ByteArray(64)))
    }

    @Test
    fun mergeChannels_interleavesYouAndDiarizedRemoteSpeakersChronologicallyWithTalkTime() {
        val mic = TranscriptionResult(
            text = "Hi everyone, let's review the release plan. Sounds good to me.",
            segments = listOf(
                TranscriptSegment(startMs = 0L, endMs = 3_000L, text = "Hi everyone, let's review the release plan."),
                TranscriptSegment(startMs = 8_000L, endMs = 10_000L, text = "Sounds good to me."),
            ),
            detectedLanguage = "en",
            engineId = "test-asr",
            modelId = "test-asr",
        )
        val remote = TranscriptionResult(
            text = "Android is ready for beta. And macOS captures screen audio now.",
            segments = listOf(
                TranscriptSegment(startMs = 3_500L, endMs = 6_000L, text = "Android is ready for beta."),
                TranscriptSegment(startMs = 6_200L, endMs = 7_800L, text = "And macOS captures screen audio now."),
            ),
            detectedLanguage = "en",
            engineId = "test-asr",
            modelId = "test-asr",
        )
        val remoteDiar = DiarizationResult(
            spans = listOf(
                SpeakerSpan("Speaker 1", 3_400L, 6_100L),
                SpeakerSpan("Speaker 2", 6_150L, 7_900L),
            ),
            namedSpeakers = mapOf("Speaker 1" to "Alice"),
            engineId = "test-diar",
            modelId = "test-diar",
        )

        val merged = DualChannelMeetingPipeline.mergeChannels(
            recordingId = "rec-meet-1",
            micTranscription = mic,
            remoteTranscription = remote,
            remoteDiarization = remoteDiar,
            attendeeHints = listOf("Bob"),
        )

        assertEquals(4, merged.segments.size)
        assertEquals("You", merged.segments[0].speakerId)
        assertEquals("Speaker 1", merged.segments[1].speakerId)
        assertEquals("Speaker 2", merged.segments[2].speakerId)
        assertEquals("You", merged.segments[3].speakerId)

        assertTrue(merged.transcriptMarkdown.contains("You"), merged.transcriptMarkdown)
        assertTrue(merged.transcriptMarkdown.contains("Alice"), merged.transcriptMarkdown)
        assertTrue(merged.transcriptMarkdown.contains("Bob"), merged.transcriptMarkdown)

        val byLabel = merged.speakers.associateBy { it.label }
        assertEquals(5L, byLabel["You"]?.talkSeconds)
        assertEquals("Alice", byLabel["Speaker 1"]?.displayName)
        assertEquals("Bob", byLabel["Speaker 2"]?.displayName)
    }
}
