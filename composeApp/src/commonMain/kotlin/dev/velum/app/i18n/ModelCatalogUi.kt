package dev.velum.app.i18n

import dev.velum.ai.engine.DEFAULT_LOCAL_LLM_MODEL_ID
import dev.velum.ai.local.DefaultLocalCatalog
import dev.velum.ai.local.DeviceComputeClass
import dev.velum.ai.local.LOCAL_MODEL_NOT_READY_MESSAGE
import dev.velum.ai.pipeline.SPEAKER_NAMES_KEPT_MESSAGE
import dev.velum.ai.local.LocalAsrRouter
import dev.velum.ai.local.detectDeviceComputeClass
import dev.velum.ai.local.SPEAKER_CACHE_NOT_DROPPED_MESSAGE
import dev.velum.ai.pipeline.AUDIO_FILE_EMPTY_MESSAGE
import dev.velum.ai.pipeline.AUDIO_FILE_MISSING_MESSAGE
import dev.velum.ai.pipeline.INSUFFICIENT_STORAGE_MESSAGE
import dev.velum.ai.pipeline.NO_AUDIO_OR_TRANSCRIPT_MESSAGE
import dev.velum.ai.pipeline.NO_TRANSCRIPT_TO_SUMMARIZE_MESSAGE
import dev.velum.ai.pipeline.PROCESSING_STOPPED_MESSAGE
import dev.velum.ai.pipeline.WAV_NO_DATA_MESSAGE

/**
 * User-facing copy for on-device models (pt-BR + en). Catalog technical
 * fields in `:ai` stay English for logs; UI must never show engine/JNI/doc paths.
 */
data class ModelUiCopy(
    val blurb: String,
    val languages: String,
)

object ModelCatalogUi {
    private val en: Map<String, ModelUiCopy> = mapOf(
        "parakeet-tdt-0.6b-v3-int8" to ModelUiCopy(
            blurb = "High accuracy for 25 European languages, including Portuguese. ~465 MB.",
            languages = "25 European languages (pt, en, es, fr, de, …)",
        ),
        "whisper-large-v3-turbo" to ModelUiCopy(
            blurb = "Best for non-European languages and mixed-language audio. ~538 MB.",
            languages = "About 99 languages (quality varies by language)",
        ),
        "whistle" to ModelUiCopy(
            blurb = "Smallest option for low-memory phones. English and several European languages. ~17 MB.",
            languages = "en, de, fr, es, it, nl, pl",
        ),
        "whisper-tiny" to ModelUiCopy(
            blurb = "Light multilingual option for low-memory phones — includes Portuguese. ~111 MB.",
            languages = "About 99 languages (includes Portuguese)",
        ),
        "sensevoice-small" to ModelUiCopy(
            blurb = "Light option for Chinese, Cantonese, Japanese, and Korean. ~156 MB.",
            languages = "zh, yue, en, ja, ko",
        ),
        "pyannote-segmentation-3.0" to ModelUiCopy(
            blurb = "Detects when speakers change in a recording. ~5 MB.",
            languages = "Works in any language",
        ),
        "3dspeaker-eres2net-base" to ModelUiCopy(
            blurb = "Matches speakers to saved voice profiles. Recommended default. ~38 MB.",
            languages = "Multilingual",
        ),
        "wespeaker-voxceleb" to ModelUiCopy(
            blurb = "Alternate speaker matching trained mainly on English. ~28 MB.",
            languages = "English-focused",
        ),
        "titanet-small" to ModelUiCopy(
            blurb = "Alternate speaker matching. ~39 MB.",
            languages = "English-focused",
        ),
        "streaming-zipformer-en-20m-mobile" to ModelUiCopy(
            blurb = "Faster live captions for English mic recordings. ~103 MB.",
            languages = "English",
        ),
        "streaming-zipformer-es-kroko" to ModelUiCopy(
            blurb = "Faster live captions for Spanish mic recordings. ~119 MB.",
            languages = "Spanish",
        ),
        "streaming-zipformer-multilang-2025-02" to ModelUiCopy(
            blurb = "Faster live captions for several Asian and other languages (not Portuguese). ~247 MB.",
            languages = "ar, en, id, ja, ru, th, vi, zh",
        ),
        "gemma-4-e4b-gpu" to ModelUiCopy(
            blurb = "Flagship on-device summaries tuned for latest iPhone and Galaxy phones. ~3.3 GB.",
            languages = "35+ tuned languages",
        ),
        "gemma-4-e4b" to ModelUiCopy(
            blurb = "On-device summaries and Ask AI — higher quality. ~3.6 GB.",
            languages = "35+ tuned languages",
        ),
        "phi-4-mini-instruct" to ModelUiCopy(
            blurb = "Crisp structured meeting notes and reasoning for flagship phones. ~3.9 GB.",
            languages = "23+ languages (en, pt, es, fr, de, …)",
        ),
        "qwen3-4b" to ModelUiCopy(
            blurb = "High-accuracy multilingual summaries and reasoning in a compact download. ~2.3 GB.",
            languages = "100+ languages (pt, en, es, zh, ja, …)",
        ),
        "gemma-4-e2b-gpu" to ModelUiCopy(
            blurb = "Fast accelerated daily summaries for modern iPhone and Galaxy phones. ~2.3 GB.",
            languages = "35+ tuned languages",
        ),
        "gemma-4-e2b" to ModelUiCopy(
            blurb = "On-device summaries and Ask AI — lighter download. ~2.5 GB.",
            languages = "35+ tuned languages",
        ),
        "deepseek-r1-qwen-1.5b" to ModelUiCopy(
            blurb = "Compact step-by-step reasoning for Ask AI and complex meeting notes. ~1.8 GB.",
            languages = "Multilingual (en, zh, pt, es, …)",
        ),
        "qwen3-1.7b" to ModelUiCopy(
            blurb = "Fast, lightweight multilingual summaries on any modern phone. ~1.7 GB.",
            languages = "100+ languages",
        ),
        "qwen2.5-1.5b-instruct" to ModelUiCopy(
            blurb = "Smallest on-device summary option for quick offline notes. ~1.6 GB.",
            languages = "29+ languages",
        ),
    )

    private val ptBr: Map<String, ModelUiCopy> = mapOf(
        "parakeet-tdt-0.6b-v3-int8" to ModelUiCopy(
            blurb = "Precisão alta, 25 idiomas europeus (inclui português). ~465 MB.",
            languages = "25 idiomas europeus (pt, en, es, fr, de, …)",
        ),
        "whisper-large-v3-turbo" to ModelUiCopy(
            blurb = "Melhor para idiomas fora da Europa e áudio misturado. ~538 MB.",
            languages = "Cerca de 99 idiomas (qualidade varia)",
        ),
        "whistle" to ModelUiCopy(
            blurb = "Menor opção para celulares com pouca memória. Inglês e alguns europeus. ~17 MB.",
            languages = "en, de, fr, es, it, nl, pl",
        ),
        "whisper-tiny" to ModelUiCopy(
            blurb = "Opção leve multilíngue para pouca memória — inclui português. ~111 MB.",
            languages = "Cerca de 99 idiomas (inclui português)",
        ),
        "sensevoice-small" to ModelUiCopy(
            blurb = "Opção leve para chinês, cantonês, japonês e coreano. ~156 MB.",
            languages = "zh, yue, en, ja, ko",
        ),
        "pyannote-segmentation-3.0" to ModelUiCopy(
            blurb = "Detecta quando os oradores mudam na gravação. ~5 MB.",
            languages = "Funciona em qualquer idioma",
        ),
        "3dspeaker-eres2net-base" to ModelUiCopy(
            blurb = "Associa oradores aos perfis de voz salvos. Recomendado. ~38 MB.",
            languages = "Multilíngue",
        ),
        "wespeaker-voxceleb" to ModelUiCopy(
            blurb = "Correspondência alternativa de oradores (foco em inglês). ~28 MB.",
            languages = "Foco em inglês",
        ),
        "titanet-small" to ModelUiCopy(
            blurb = "Correspondência alternativa de oradores. ~39 MB.",
            languages = "Foco em inglês",
        ),
        "streaming-zipformer-en-20m-mobile" to ModelUiCopy(
            blurb = "Legendas ao vivo mais rápidas para inglês. ~103 MB.",
            languages = "Inglês",
        ),
        "streaming-zipformer-es-kroko" to ModelUiCopy(
            blurb = "Legendas ao vivo mais rápidas para espanhol. ~119 MB.",
            languages = "Espanhol",
        ),
        "streaming-zipformer-multilang-2025-02" to ModelUiCopy(
            blurb = "Legendas ao vivo para vários idiomas asiáticos e outros (sem português). ~247 MB.",
            languages = "ar, en, id, ja, ru, th, vi, zh",
        ),
        "gemma-4-e4b-gpu" to ModelUiCopy(
            blurb = "Resumos de alta qualidade otimizados para iPhone e Galaxy recentes. ~3,3 GB.",
            languages = "35+ idiomas ajustados",
        ),
        "gemma-4-e4b" to ModelUiCopy(
            blurb = "Resumos e Perguntar à IA no aparelho — maior qualidade. ~3,6 GB.",
            languages = "35+ idiomas ajustados",
        ),
        "phi-4-mini-instruct" to ModelUiCopy(
            blurb = "Notas estruturadas e raciocínio forte para celulares topo de linha. ~3,9 GB.",
            languages = "23+ idiomas (en, pt, es, fr, de, …)",
        ),
        "qwen3-4b" to ModelUiCopy(
            blurb = "Alta precisão multilíngue e raciocínio em um download compacto. ~2,3 GB.",
            languages = "100+ idiomas (pt, en, es, zh, ja, …)",
        ),
        "gemma-4-e2b-gpu" to ModelUiCopy(
            blurb = "Resumos diários rápidos para iPhone e Galaxy modernos. ~2,3 GB.",
            languages = "35+ idiomas ajustados",
        ),
        "gemma-4-e2b" to ModelUiCopy(
            blurb = "Resumos e Perguntar à IA no aparelho — download mais leve. ~2,5 GB.",
            languages = "35+ idiomas ajustados",
        ),
        "deepseek-r1-qwen-1.5b" to ModelUiCopy(
            blurb = "Raciocínio passo a passo compacto para Perguntar à IA e reuniões complexas. ~1,8 GB.",
            languages = "Multilíngue (en, zh, pt, es, …)",
        ),
        "qwen3-1.7b" to ModelUiCopy(
            blurb = "Resumos multilíngues rápidos e leves em qualquer celular moderno. ~1,7 GB.",
            languages = "100+ idiomas",
        ),
        "qwen2.5-1.5b-instruct" to ModelUiCopy(
            blurb = "Menor opção de resumo offline para notas rápidas no aparelho. ~1,6 GB.",
            languages = "29+ idiomas",
        ),
    )

    fun copyFor(localeTag: String, modelId: String): ModelUiCopy {
        val table = if (localeTag.startsWith("pt", ignoreCase = true)) ptBr else en
        return table[modelId]
            ?: en[modelId]
            ?: ModelUiCopy(blurb = modelId, languages = "")
    }

    fun coveredIds(): Set<String> = en.keys

    /** ASR + diarization + embedding + light LLM for first-run “recommended” pack. */
    fun recommendedModelIds(
        languageHint: String?,
        deviceClass: DeviceComputeClass = detectDeviceComputeClass(),
    ): List<String> {
        val asr = LocalAsrRouter.chooseModelId(languageHint = languageHint, deviceClass = deviceClass)
        return listOf(
            asr,
            "pyannote-segmentation-3.0",
            "3dspeaker-eres2net-base",
            DEFAULT_LOCAL_LLM_MODEL_ID,
        ).distinct()
    }

    /** "1.2 GB" / "465 MB", for download sizes and free space. */
    fun formatBytes(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) "${(mb / 1024.0 * 10).toInt() / 10.0} GB" else "${mb.toInt()} MB"
    }

    /** Fills a "%1 ... %2" template. */
    fun fill(template: String, first: String, second: String): String =
        template.replace("%1", first).replace("%2", second)

    fun recommendedAsrDisplayName(languageHint: String?, deviceClass: DeviceComputeClass): String {
        val id = LocalAsrRouter.chooseModelId(languageHint = languageHint, deviceClass = deviceClass)
        return DefaultLocalCatalog.firstOrNull { it.id == id }?.displayName ?: id
    }
}


/**
 * Stored processing failures come from common code and engines in English, sometimes with file paths. Show each
 * known one in the app's language, matched on the stable start of its text so failures saved by older versions are
 * translated too (#348). Unknown failures use the generic message already shown by the screen.
 */
internal fun processingFailureText(raw: String?, strings: Strings): String? {
    if (raw == null) return null
    val ux = strings.ux
    return when {
        raw == LOCAL_MODEL_NOT_READY_MESSAGE || LEGACY_MODEL_NOT_READY.containsMatchIn(raw) -> ux.localModelNotReady
        raw == INSUFFICIENT_STORAGE_MESSAGE -> ux.insufficientStorage
        raw.startsWith("API key required") -> strings.added.processingFailedApiKey
        raw == AUDIO_FILE_MISSING_MESSAGE -> strings.added.processingFailedAudioMissing
        raw == AUDIO_FILE_EMPTY_MESSAGE -> strings.added.processingFailedAudioEmpty
        raw == WAV_NO_DATA_MESSAGE -> strings.added.processingFailedWavNoData
        raw == SPEAKER_CACHE_NOT_DROPPED_MESSAGE -> strings.added.speakerCacheNotDropped
        raw == SPEAKER_NAMES_KEPT_MESSAGE -> strings.speakerNamesKept
        raw.startsWith("Unsupported audio format (") -> ux.processingFailedUnsupportedFormat
        raw == NO_TRANSCRIPT_TO_SUMMARIZE_MESSAGE -> ux.processingFailedNoTranscript
        raw == NO_AUDIO_OR_TRANSCRIPT_MESSAGE -> ux.processingFailedNoAudio
        raw.startsWith("Audio is too large to process") -> ux.processingFailedTooLarge
        MODEL_FILES_MISSING.containsMatchIn(raw) -> ux.processingFailedModelFiles
        MODEL_PRODUCED_NO_TEXT.containsMatchIn(raw) -> ux.processingFailedNoText
        LOCAL_ENGINE_FAILED.containsMatchIn(raw) -> ux.processingFailedLocalEngine
        raw == PROCESSING_STOPPED_MESSAGE || raw in LEGACY_PROCESSING_STOPPED -> ux.processingStoppedByAndroid
        else -> null
    }
}

private val MODEL_FILES_MISSING = Regex(
    "^(ASR model directory missing|Model archive at .* is not extracted|(Whisper|SenseVoice|Parakeet/transducer) ASR config " +
        "incomplete|Whistle weights missing|Diarization segmentation ONNX missing|Speaker embedding ONNX missing|" +
        "Local LLM weights missing)",
)
private val MODEL_PRODUCED_NO_TEXT = Regex("^[\\w -]{1,40} returned empty (text|transcript)\\b")
private val LOCAL_ENGINE_FAILED = Regex("^(Needle whistle transcription failed|needle_load failed|Whistle/Needle requires 16 kHz)")

/** What the worker saved before #348, in the system language. */
private val LEGACY_PROCESSING_STOPPED = setOf(
    "Processing was stopped by Android because it could not run in the foreground. Open Velum and retry.",
    "O processamento foi interrompido pelo Android porque não pôde rodar em primeiro plano. Abra o Velum e tente de novo.",
)

/** Recordings that failed before #260 keep the old text, with a model id and status, in their saved error. */
private val LEGACY_MODEL_NOT_READY = Regex("""^Local .* is not Ready\b""")
