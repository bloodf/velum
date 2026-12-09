package dev.velum.ai.local.asr

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopLocalAsrRuntimeTest {
    @Test
    fun parseOfflineOutput_segmentsSherpaJsonWithTokenTimestamps() {
        val raw = """
            {"text": "Hello team. Ready to ship?", "tokens": ["▁Hello", "▁team.", "▁Ready", "▁to", "▁ship?"], "timestamps": [0.1, 0.4, 1.5, 1.8, 2.2], "lang": "en"}
        """.trimIndent()
        val parsed = SherpaDesktopRunner.parseOfflineOutput(raw)
        assertEquals("en", parsed.language)
        assertEquals(2, parsed.segments.size)
        assertEquals("Hello team.", parsed.segments[0].text)
        assertEquals(100L, parsed.segments[0].startMs)
        assertEquals("Ready to ship?", parsed.segments[1].text)
        assertEquals(1500L, parsed.segments[1].startMs)
    }

    @Test
    fun parseDiarizationSpans_extractsSpeakerIntervals() {
        val raw = """
            0.00 -- 4.25 speaker_0
            4.50 -- 9.10 speaker_1
        """.trimIndent()
        val spans = SherpaDesktopRunner.parseDiarizationSpans(raw)
        assertEquals(2, spans.size)
        assertEquals("Speaker 1", spans[0].speakerId)
        assertEquals(0L, spans[0].startMs)
        assertEquals(4250L, spans[0].endMs)
        assertEquals("Speaker 2", spans[1].speakerId)
        assertEquals(4500L, spans[1].startMs)
        assertEquals(9100L, spans[1].endMs)
    }

    @Test
    fun buildOfflineCommand_detectsWhisperAndParakeetModelLayouts() {
        val dir = Files.createTempDirectory("velum-sherpa-layout").toFile()
        try {
            dir.resolve("tokens.txt").writeText("a 0\n")
            dir.resolve("encoder.int8.onnx").writeBytes(byteArrayOf(1))
            dir.resolve("decoder.int8.onnx").writeBytes(byteArrayOf(1))
            dir.resolve("joiner.int8.onnx").writeBytes(byteArrayOf(1))
            val bin = dir.resolve("sherpa-onnx-offline")
            val wav = dir.resolve("audio.wav")
            val whisperCmd = assertNotNull(
                SherpaDesktopRunner.buildOfflineCommand(bin, dir, "whisper-large-v3-turbo", wav, "pt-BR"),
            )
            assertTrue(whisperCmd.any { it.startsWith("--whisper-encoder=") })
            assertTrue(whisperCmd.contains("--whisper-language=pt"))

            val parakeetCmd = assertNotNull(
                SherpaDesktopRunner.buildOfflineCommand(bin, dir, "parakeet-tdt-0.6b-v3", wav, null),
            )
            assertTrue(parakeetCmd.any { it.startsWith("--joiner=") })
        } finally {
            dir.deleteRecursively()
        }
    }
}
