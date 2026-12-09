package dev.velum.ai.local.asr

import dev.velum.ai.engine.DiarizationResult
import dev.velum.ai.engine.SpeakerSpan
import dev.velum.ai.pipeline.TranscriptFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SherpaTokenSegmenterTest {
    @Test
    fun splitsSentencePieceTokensAtPauseAndPunctuationForSubWindowSpeakerAttribution() {
        val tokens = listOf(
            "▁Hello", "▁team.",
            "▁Let's", "▁ship", "▁Velum", "▁today",
            "▁Sounds", "▁great!",
        )
        val timestamps = listOf(
            0.2f, 0.5f,
            2.1f, 2.5f, 2.9f, 3.3f,
            5.0f, 5.4f,
        )
        val segments = SherpaTokenSegmenter.segment(
            fallbackText = "Hello team. Let's ship Velum today Sounds great!",
            tokens = tokens,
            timestampsSeconds = timestamps,
        )
        assertEquals(3, segments.size)
        assertEquals("Hello team.", segments[0].text)
        assertEquals(200L, segments[0].startMs)
        assertEquals(500L, segments[0].endMs)

        assertEquals("Let's ship Velum today", segments[1].text)
        assertEquals(2100L, segments[1].startMs)
        assertEquals(3300L, segments[1].endMs)

        assertEquals("Sounds great!", segments[2].text)
        assertEquals(5000L, segments[2].startMs)
        assertEquals(5400L, segments[2].endMs)

        // Verify two speakers within a single 30 s window receive distinct attributions.
        val diarization = DiarizationResult(
            spans = listOf(
                SpeakerSpan(speakerId = "Speaker 1", startMs = 0L, endMs = 4000L),
                SpeakerSpan(speakerId = "Speaker 2", startMs = 4500L, endMs = 6000L),
            ),
            namedSpeakers = mapOf("Speaker 1" to "Alice", "Speaker 2" to "Bob"),
            engineId = "test",
            modelId = "test",
        )
        val merged = TranscriptFormatter.mergeSpeakerLabels(segments, diarization)
        assertEquals("Speaker 1", merged[0].speakerId)
        assertEquals("Speaker 1", merged[1].speakerId)
        assertEquals("Speaker 2", merged[2].speakerId)
    }

    @Test
    fun decodesBpeGPrefixAndSkipsSpecialTokens() {
        val tokens = listOf("<|en|>", "ĠGood", "Ġmorning", "Ġeveryone.")
        val timestamps = listOf(0.0f, 0.4f, 0.9f, 1.4f)
        val segments = SherpaTokenSegmenter.segment("Good morning everyone.", tokens, timestamps)
        assertEquals(1, segments.size)
        assertEquals("Good morning everyone.", segments[0].text)
        assertEquals(400L, segments[0].startMs)
        assertEquals(1400L, segments[0].endMs)
    }

    @Test
    fun fallsBackToSingleSegmentWhenTimestampsEmpty() {
        val segments = SherpaTokenSegmenter.segment("Single fallback", emptyList(), emptyList())
        assertEquals(1, segments.size)
        assertEquals("Single fallback", segments[0].text)
        assertTrue(segments[0].startMs == 0L && segments[0].endMs == 0L)
    }
}
