package dev.velum.ai.local.asr

import dev.velum.ai.engine.DiarizationResult
import dev.velum.ai.engine.LlmRequest
import dev.velum.ai.engine.LlmResult
import dev.velum.ai.engine.SpeakerSpan
import dev.velum.ai.engine.TranscriptSegment
import dev.velum.ai.engine.TranscriptionResult
import dev.velum.ai.local.VoiceProfileStore
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * macOS / JVM local ASR & diarization runtime (#31).
 *
 * Executes a locally installed `sherpa-onnx-offline` / `sherpa-onnx-offline-speaker-diarization`
 * binary (located via `VELUM_SHERPA_BIN`, `~/.velum/bin/`, or `PATH`) against the downloaded
 * SHA-256-verified model directory, parsing token timestamps through [SherpaTokenSegmenter] for
 * fine-grained speaker attribution. Fails loudly with actionable setup instructions if the native
 * binary or weights are absent; never fabricates transcript text.
 */
actual class LocalAsrRuntime actual constructor() {
    actual suspend fun transcribe(
        pcmOrEncoded: ByteArray,
        sampleRateHz: Int,
        languageHint: String?,
        modelId: String,
        modelPath: String,
        initialPrompt: String?,
    ): TranscriptionResult = withContext(Dispatchers.IO) {
        val modelDir = File(modelPath)
        if (!modelDir.exists()) {
            throw UnsupportedOperationException(
                "Local ASR model directory missing at $modelPath. Download the model in Model manager first.",
            )
        }
        val bin = SherpaDesktopRunner.findOfflineBinary()
            ?: throw UnsupportedOperationException(
                "Local ASR (sherpa-onnx) binary not found on desktop. " +
                    "Install sherpa-onnx-offline in ~/.velum/bin or set VELUM_SHERPA_BIN, or switch Transcription to API. modelId=$modelId",
            )
        val wavFile = Files.createTempFile("velum-asr-", ".wav").toFile()
        try {
            SherpaDesktopRunner.writePcm16MonoWav(wavFile, pcmOrEncoded, sampleRateHz)
            val cmd = SherpaDesktopRunner.buildOfflineCommand(bin, modelDir, modelId, wavFile, languageHint)
                ?: throw UnsupportedOperationException(
                    "Incomplete sherpa-onnx model weights under $modelPath for modelId=$modelId.",
                )
            val output = SherpaDesktopRunner.exec(cmd, timeoutSeconds = 300L)
                ?: throw IllegalStateException("sherpa-onnx-offline execution failed or timed out for modelId=$modelId")
            val parsed = SherpaDesktopRunner.parseOfflineOutput(output)
            if (parsed.text.isBlank()) {
                throw IllegalStateException("sherpa-onnx-offline returned empty transcript for modelId=$modelId")
            }
            TranscriptionResult(
                text = parsed.text,
                segments = parsed.segments,
                detectedLanguage = parsed.language ?: languageHint,
                engineId = "local-asr",
                modelId = modelId,
            )
        } finally {
            wavFile.delete()
        }
    }

    actual suspend fun diarize(
        pcmOrEncoded: ByteArray,
        sampleRateHz: Int,
        modelId: String,
        modelPath: String,
        embeddingModelPath: String,
        voiceProfiles: VoiceProfileStore?,
        recordingId: String?,
        matchThreshold: Float,
    ): DiarizationResult = withContext(Dispatchers.IO) {
        val bin = SherpaDesktopRunner.findDiarizationBinary()
            ?: throw UnsupportedOperationException(
                "Local diarization binary (sherpa-onnx-offline-speaker-diarization) not found on desktop. " +
                    "Install it in ~/.velum/bin or set VELUM_SHERPA_DIAR_BIN. modelId=$modelId",
            )
        val segOnnx = SherpaDesktopRunner.findOnnx(File(modelPath))
            ?: throw UnsupportedOperationException("Diarization segmentation ONNX missing under $modelPath")
        val embOnnx = SherpaDesktopRunner.findOnnx(File(embeddingModelPath))
            ?: throw UnsupportedOperationException("Speaker embedding ONNX missing under $embeddingModelPath")
        val wavFile = Files.createTempFile("velum-diar-", ".wav").toFile()
        try {
            SherpaDesktopRunner.writePcm16MonoWav(wavFile, pcmOrEncoded, sampleRateHz)
            val cmd = listOf(
                bin.absolutePath,
                "--segmentation-pyannote-model=${segOnnx.absolutePath}",
                "--embedding-model=${embOnnx.absolutePath}",
                "--num-threads=4",
                wavFile.absolutePath,
            )
            val output = SherpaDesktopRunner.exec(cmd, timeoutSeconds = 300L)
                ?: throw IllegalStateException("sherpa-onnx diarization failed for modelId=$modelId")
            val spans = SherpaDesktopRunner.parseDiarizationSpans(output)
            DiarizationResult(
                spans = spans,
                engineId = "local-diar",
                modelId = modelId,
            )
        } finally {
            wavFile.delete()
        }
    }

    actual suspend fun complete(
        request: LlmRequest,
        modelId: String,
        modelPath: String,
    ): LlmResult {
        throw UnsupportedOperationException(
            "Local LLM on JVM desktop requires an OpenAI-compatible local server (Ollama / LM Studio) configured in Settings -> API. modelId=$modelId",
        )
    }
}

internal object SherpaDesktopRunner {
    private val json = Json { ignoreUnknownKeys = true }
    private val diarLineRegex = Regex("""(\d+(?:\.\d+)?)\s*--\s*(\d+(?:\.\d+)?)\s+speaker_(\d+)""", RegexOption.IGNORE_CASE)

    data class ParsedOfflineResult(
        val text: String,
        val segments: List<TranscriptSegment>,
        val language: String?,
    )

    fun findOfflineBinary(): File? = findBinary("VELUM_SHERPA_BIN", "sherpa-onnx-offline")
    fun findDiarizationBinary(): File? = findBinary("VELUM_SHERPA_DIAR_BIN", "sherpa-onnx-offline-speaker-diarization")

    private fun findBinary(envVar: String, defaultName: String): File? {
        System.getenv(envVar)?.takeIf { it.isNotBlank() }?.let { path ->
            val f = File(path)
            if (f.isFile && f.canExecute()) return f
        }
        val homeBin = File(System.getProperty("user.home"), ".velum/bin/$defaultName")
        if (homeBin.isFile && homeBin.canExecute()) return homeBin
        val pathEnv = System.getenv("PATH").orEmpty()
        for (dir in pathEnv.split(File.pathSeparator)) {
            if (dir.isBlank()) continue
            val candidate = File(dir, defaultName)
            if (candidate.isFile && candidate.canExecute()) return candidate
        }
        return null
    }

    fun findOnnx(dir: File): File? {
        if (dir.isFile && dir.name.endsWith(".onnx", ignoreCase = true)) return dir
        if (!dir.exists()) return null
        return dir.walkTopDown().firstOrNull { it.isFile && it.name.endsWith(".onnx", ignoreCase = true) }
    }

    private fun findMatching(dir: File, needle: String): File? {
        val all = dir.walkTopDown()
            .filter { it.isFile && it.name.lowercase().contains(needle) && it.name.endsWith(".onnx") }
            .toList()
        return all.firstOrNull { it.name.contains("int8", ignoreCase = true) } ?: all.firstOrNull()
    }

    fun buildOfflineCommand(
        bin: File,
        modelDir: File,
        modelId: String,
        wavFile: File,
        languageHint: String?,
    ): List<String>? {
        val tokens = modelDir.walkTopDown().firstOrNull { it.isFile && it.name.lowercase().contains("tokens") && it.name.endsWith(".txt") }
            ?: return null
        val args = mutableListOf(bin.absolutePath, "--tokens=${tokens.absolutePath}", "--num-threads=4")
        when {
            modelId.contains("whisper", ignoreCase = true) -> {
                val enc = findMatching(modelDir, "encoder") ?: return null
                val dec = findMatching(modelDir, "decoder") ?: return null
                args += "--whisper-encoder=${enc.absolutePath}"
                args += "--whisper-decoder=${dec.absolutePath}"
                if (!languageHint.isNullOrBlank() && languageHint != "auto") {
                    args += "--whisper-language=${languageHint.substringBefore('-')}"
                }
            }
            modelId.contains("sense", ignoreCase = true) -> {
                val model = findOnnx(modelDir) ?: return null
                args += "--sense-voice-model=${model.absolutePath}"
                args += "--sense-voice-use-itn=1"
            }
            else -> {
                val enc = findMatching(modelDir, "encoder") ?: return null
                val dec = findMatching(modelDir, "decoder") ?: return null
                val joiner = findMatching(modelDir, "joiner") ?: return null
                args += "--encoder=${enc.absolutePath}"
                args += "--decoder=${dec.absolutePath}"
                args += "--joiner=${joiner.absolutePath}"
            }
        }
        args += wavFile.absolutePath
        return args
    }

    fun parseOfflineOutput(rawOutput: String): ParsedOfflineResult {
        val jsonLine = rawOutput.lineSequence()
            .map { it.trim() }
            .lastOrNull { it.startsWith("{") && it.endsWith("}") }
        if (jsonLine != null) {
            val parsed = runCatching {
                val obj = json.parseToJsonElement(jsonLine).jsonObject
                val text = obj["text"]?.jsonPrimitive?.content?.trim().orEmpty()
                val tokens = obj["tokens"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
                val timestamps = obj["timestamps"]?.jsonArray?.mapNotNull { it.jsonPrimitive.floatOrNull }.orEmpty()
                val lang = obj["lang"]?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
                val segments = SherpaTokenSegmenter.segment(text, tokens, timestamps)
                ParsedOfflineResult(text = text, segments = segments, language = lang)
            }.getOrNull()
            if (parsed != null && parsed.text.isNotBlank()) return parsed
        }
        val plain = rawOutput.trim()
        return ParsedOfflineResult(
            text = plain,
            segments = if (plain.isEmpty()) emptyList() else listOf(TranscriptSegment(0L, 0L, plain)),
            language = null,
        )
    }

    fun parseDiarizationSpans(rawOutput: String): List<SpeakerSpan> =
        rawOutput.lineSequence().mapNotNull { line ->
            val m = diarLineRegex.find(line) ?: return@mapNotNull null
            val startMs = (m.groupValues[1].toDouble() * 1000.0).toLong().coerceAtLeast(0L)
            val endMs = (m.groupValues[2].toDouble() * 1000.0).toLong().coerceAtLeast(startMs)
            val idx = m.groupValues[3].toIntOrNull()?.plus(1) ?: 1
            SpeakerSpan(speakerId = "Speaker $idx", startMs = startMs, endMs = endMs)
        }.toList()

    fun writePcm16MonoWav(file: File, pcm: ByteArray, sampleRateHz: Int) {
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + pcm.size)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1)
            putShort(1)
            putInt(sampleRateHz)
            putInt(sampleRateHz * 2)
            putShort(2)
            putShort(16)
            put("data".toByteArray())
            putInt(pcm.size)
        }.array()
        file.outputStream().use { out ->
            out.write(header)
            out.write(pcm)
        }
    }

    fun exec(cmd: List<String>, timeoutSeconds: Long): String? = runCatching {
        val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        if (!proc.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            return null
        }
        if (proc.exitValue() != 0) null else out
    }.getOrNull()
}
