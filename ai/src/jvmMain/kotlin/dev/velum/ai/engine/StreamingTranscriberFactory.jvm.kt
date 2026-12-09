package dev.velum.ai.engine

import dev.velum.ai.local.asr.LocalAsrRuntime
import dev.velum.ai.local.asr.SherpaDesktopRunner
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Chunked near-live streaming transcriber on JVM / macOS (#31).
 * Uses overlapping 4-second windows against [LocalAsrRuntime] when sherpa-onnx is installed.
 */
actual fun createStreamingTranscriber(
    modelPath: String?,
    modelId: String,
): StreamingTranscriber {
    val path = modelPath?.takeIf { it.isNotBlank() && File(it).exists() }
        ?: throw UnsupportedOperationException("Streaming ASR model not installed on desktop. modelId=$modelId")
    if (SherpaDesktopRunner.findOfflineBinary() == null) {
        throw UnsupportedOperationException(
            "Streaming ASR requires sherpa-onnx-offline installed in ~/.velum/bin or VELUM_SHERPA_BIN. modelId=$modelId",
        )
    }
    return DesktopChunkedStreamingTranscriber(modelPath = path, modelId = modelId)
}

private class DesktopChunkedStreamingTranscriber(
    private val modelPath: String,
    private val modelId: String,
) : StreamingTranscriber {
    override val engineId: String = "local-asr-desktop-stream"
    override var onPartial: (markdown: String) -> Unit = {}

    private val runtime = LocalAsrRuntime()
    private val buffer = ByteArrayOutputStream()
    private val committed = StringBuilder()
    private var sampleRate = 16_000
    private var lang: String? = null
    private var prompt: String? = null
    private var cancelled = false

    override suspend fun start(
        sampleRateHz: Int,
        languageHint: String?,
        initialPrompt: String?,
    ) {
        sampleRate = sampleRateHz
        lang = languageHint
        prompt = initialPrompt
        cancelled = false
        buffer.reset()
        committed.clear()
    }

    override suspend fun pushPcm(pcm16Le: ByteArray) {
        if (cancelled || pcm16Le.isEmpty()) return
        buffer.write(pcm16Le)
        val windowBytes = sampleRate * 2 * 4 // 4-second chunk
        if (buffer.size() < windowBytes) return
        val chunk = buffer.toByteArray()
        buffer.reset()
        val res = runCatching {
            runtime.transcribe(chunk, sampleRate, lang, modelId, modelPath, prompt)
        }.getOrNull() ?: return
        if (!cancelled && res.text.isNotBlank()) {
            if (committed.isNotEmpty()) committed.append(' ')
            committed.append(res.text.trim())
            onPartial(committed.toString())
        }
    }

    override suspend fun finish(): String {
        if (cancelled) return ""
        val tail = buffer.toByteArray()
        buffer.reset()
        if (tail.size >= sampleRate) { // >= 0.5 s tail
            runCatching {
                runtime.transcribe(tail, sampleRate, lang, modelId, modelPath, prompt)
            }.getOrNull()?.text?.trim()?.takeIf { it.isNotBlank() }?.let {
                if (committed.isNotEmpty()) committed.append(' ')
                committed.append(it)
                onPartial(committed.toString())
            }
        }
        return committed.toString()
    }

    override suspend fun cancel() {
        cancelled = true
        buffer.reset()
        committed.clear()
    }
}
