package dev.velum.ai.engine

import dev.velum.ai.local.AsrSizeTier
import dev.velum.ai.local.LocalAsrRouter
import dev.velum.ai.local.LocalModelManager
import dev.velum.ai.local.detectDeviceComputeClass
import dev.velum.core.model.AiProviderSettings
import dev.velum.core.model.ComputeMode

/** Outcome of checking whether Local is ready for a task, else prompt the user. */
sealed class ModeResolution {
    data object Initializing : ModeResolution()
    data class Proceed(val mode: ComputeMode) : ModeResolution()
    data class NeedLocalModel(
        val task: AiTask,
        val modelId: String,
        val displayName: String,
    ) : ModeResolution()
}

const val DEFAULT_LOCAL_ASR_MODEL_ID = "parakeet-tdt-0.6b-v3-int8"
const val DEFAULT_LOCAL_DIARIZATION_MODEL_ID = "pyannote-segmentation-3.0"
const val DEFAULT_LOCAL_EMBEDDING_MODEL_ID = "3dspeaker-eres2net-base"

/** The model to offer when none is usable; the first-run recommendation downloads this one too. */
const val DEFAULT_LOCAL_LLM_MODEL_ID = "gemma-4-e2b"

/** Models the on-device runtime can load, best first. It reads .litertlm or .task, so a GGUF model can't be picked here. */
private val AUTOMATIC_LOCAL_LLM_MODEL_IDS = listOf(
    "gemma-4-e4b-gpu",
    "gemma-4-e4b",
    "phi-4-mini-instruct",
    "qwen3-4b",
    "gemma-4-e2b-gpu",
    DEFAULT_LOCAL_LLM_MODEL_ID,
    "deepseek-r1-qwen-1.5b",
    "qwen3-1.7b",
    "qwen2.5-1.5b-instruct",
)

/**
 * The one place that decides which local LLM runs (#260). A selected model is used as chosen, and is never
 * swapped for another one. With nothing selected, it is the best one already downloaded, else the default.
 */
fun resolveLocalLlmModelId(selected: String?, modelManager: LocalModelManager): String =
    selected?.takeIf { it.isNotBlank() }
        ?: AUTOMATIC_LOCAL_LLM_MODEL_IDS.firstOrNull { modelManager.isReady(it) }
        ?: DEFAULT_LOCAL_LLM_MODEL_ID

fun requiredLocalModelId(task: AiTask, settings: AiProviderSettings, modelManager: LocalModelManager): String = when (task) {
    AiTask.Transcription -> requiredLocalAsrModelId(settings)
    AiTask.Diarization ->
        settings.localDiarizationModelId?.takeIf { it.isNotBlank() }
            ?: DEFAULT_LOCAL_DIARIZATION_MODEL_ID
    AiTask.Summary -> resolveLocalLlmModelId(settings.localLlmModelId, modelManager)
}

fun requiredLocalAsrModelId(settings: AiProviderSettings): String =
    settings.localAsrModelId?.takeIf { it.isNotBlank() }
        ?: LocalAsrRouter.chooseModelId(
            languageHint = settings.audioLanguage,
            tier = parseAsrTier(settings.asrSizeTier),
            deviceClass = detectDeviceComputeClass(),
        )

fun parseAsrTier(raw: String?): AsrSizeTier = when (raw?.lowercase()) {
    "tiny" -> AsrSizeTier.Tiny
    "standard" -> AsrSizeTier.Standard
    "quality" -> AsrSizeTier.Quality
    else -> AsrSizeTier.Auto
}

/**
 * Default is [ComputeMode.Local]. If Local is selected but the required model is not Ready,
 * return [ModeResolution.NeedLocalModel] so UI can offer Download or switch to API —
 * never silently fail.
 */
fun resolveModeOrPrompt(
    task: AiTask,
    settings: AiProviderSettings,
    modelManager: LocalModelManager,
): ModeResolution {
    val mode = when (task) {
        AiTask.Transcription -> settings.transcriptionMode
        AiTask.Diarization -> settings.diarizationMode
        AiTask.Summary -> settings.summaryMode
    }
    if (mode == ComputeMode.Api) return ModeResolution.Proceed(ComputeMode.Api)

    if (!modelManager.initialized.value) return ModeResolution.Initializing

    val modelId = requiredLocalModelId(task, settings, modelManager)
    if (!modelManager.isReady(modelId)) {
        val name = modelManager.stateFor(modelId)?.spec?.displayName ?: modelId
        return ModeResolution.NeedLocalModel(task, modelId, name)
    }
    if (task == AiTask.Diarization) {
        val embedReady = listOf(
            DEFAULT_LOCAL_EMBEDDING_MODEL_ID,
            "wespeaker-voxceleb",
            "titanet-small",
        ).any { modelManager.isReady(it) }
        if (!embedReady) {
            val embedId = DEFAULT_LOCAL_EMBEDDING_MODEL_ID
            val name = modelManager.stateFor(embedId)?.spec?.displayName ?: embedId
            return ModeResolution.NeedLocalModel(task, embedId, name)
        }
    }
    return ModeResolution.Proceed(ComputeMode.Local)
}

/** Action callers wait for verification before selecting a model or prompting for a download. */
suspend fun resolveModeAfterInitialization(
    task: AiTask,
    settings: () -> AiProviderSettings,
    modelManager: LocalModelManager,
): ModeResolution {
    modelManager.awaitInitialization()
    return resolveModeOrPrompt(task, settings(), modelManager)
}

/**
 * The user is switching [task] to Local: check that mode, not the one currently saved. Reading the saved mode
 * (for example Api) returned Proceed(Api) without looking at the model, so Local was saved with no model
 * installed and the download prompt never appeared. Waits for model verification like other actions.
 */
suspend fun resolveLocalSelection(
    task: AiTask,
    settings: () -> AiProviderSettings,
    modelManager: LocalModelManager,
): ModeResolution {
    modelManager.awaitInitialization()
    val local = settings().let {
        when (task) {
            AiTask.Transcription -> it.copy(transcriptionMode = ComputeMode.Local)
            AiTask.Diarization -> it.copy(diarizationMode = ComputeMode.Local)
            AiTask.Summary -> it.copy(summaryMode = ComputeMode.Local)
        }
    }
    return resolveModeOrPrompt(task, local, modelManager)
}

