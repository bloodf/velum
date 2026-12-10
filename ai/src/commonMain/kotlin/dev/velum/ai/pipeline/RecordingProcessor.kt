package dev.velum.ai.pipeline

import dev.velum.ai.ApiErrorSanitizer
import dev.velum.ai.MissingApiKeyException
import dev.velum.ai.AiApiException
import dev.velum.ai.audio.OpusDecoder
import dev.velum.ai.audio.createOpusDecoder
import dev.velum.ai.engine.AiTask
import dev.velum.ai.engine.AiTaskRouter
import dev.velum.ai.engine.AudioInput
import dev.velum.ai.engine.DEFAULT_LOCAL_DIARIZATION_MODEL_ID
import dev.velum.ai.engine.JobProgress
import dev.velum.ai.engine.Transcriber
import dev.velum.ai.engine.TranscriptionResult
import dev.velum.ai.engine.LlmRequest
import dev.velum.ai.engine.requiredLocalAsrModelId
import dev.velum.ai.local.ModelNotReadyException
import dev.velum.ai.local.ModelStoreDir
import dev.velum.ai.local.defaultModelStoreRoot
import dev.velum.ai.local.walkFiles
import dev.velum.core.data.VelumRepository
import dev.velum.core.data.WipeGate
import dev.velum.core.integrations.ChatGptOAuthStore
import dev.velum.core.model.ProcessingWarning
import dev.velum.core.model.ComputeMode
import dev.velum.core.settings.AiApiTask
import dev.velum.core.settings.AiBaseUrl
import dev.velum.core.settings.ApiModelOverride
import dev.velum.core.settings.ApiProtocolMode
import dev.velum.core.settings.SettingsRepository
import dev.velum.core.skills.AiSkillPromptComposer
import dev.velum.core.skills.AiSkillScope
import dev.velum.core.templates.BuiltinTemplateCatalog
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext

/** Progress message when the Ogg source ended mid-page; only the decodable part is processed. */
const val TRUNCATED_AUDIO_MESSAGE = "Audio file is truncated; processing the part that could be decoded"
/** Bytes read to tell an Ogg or WAV file apart when the file name does not say. */
private const val SNIFF_BYTES = 16

/** A WAV with more chunks than this before its data chunk is treated as having none. */
private const val MAX_WAV_CHUNKS = 4096

/** Saved as the processing error when the disk is full; the UI matches this exact text to translate it (#348). */
const val INSUFFICIENT_STORAGE_MESSAGE =
    "Not enough free storage to process this recording. Free up space and try again."

/** Saved failure texts the UI shows in the app's language; keep them stable (#348). */
const val NO_TRANSCRIPT_TO_SUMMARIZE_MESSAGE = "This recording has no transcript to summarize."
const val NO_AUDIO_OR_TRANSCRIPT_MESSAGE = "Recording has no local audio path and no existing transcript."
const val PROCESSING_STOPPED_MESSAGE =
    "Processing was stopped by Android because it could not run in the foreground. Open Velum and try again."

/** Stored as the failure text when a rerun can't name speakers; shown translated by the app. */
const val SPEAKER_NAMES_KEPT_MESSAGE =
    "The voice key is unavailable, so speakers can't be named again. Your names were kept; try again after unlocking."

/** A rerun that must not overwrite names the user typed because the voice key is unavailable. */
class SpeakerNamesUnavailableException : IllegalStateException(SPEAKER_NAMES_KEPT_MESSAGE)

/** True when [t] or a cause reports a full disk (ENOSPC); message text is all common code can see. */
internal fun isOutOfStorage(t: Throwable): Boolean {
    val chain = generateSequence(t) { it.cause }.take(8).toList()
    // AiApiException text comes from a remote provider, not this device's disk; wrappers copy it
    // into their own message (RuntimeException(cause)), so any provider error in the chain rules it out.
    if (chain.any { it is AiApiException }) return false
    return chain.any { e ->
        val m = e.message.orEmpty()
        m.contains("ENOSPC") || m.contains("No space left", ignoreCase = true) || m.contains("disk is full", ignoreCase = true)
    }
}

/** A spill dir untouched for this long belongs to no live job (a decode keeps appending to its file). */
const val STALE_PCM_SPILL_AGE_MS: Long = 24L * 60L * 60L * 1000L

/**
 * Removes spilled PCM dirs (`tmp/pcm-*`) left by a process death mid-decode, but only when nothing inside them
 * (nor the dir itself) changed since [olderThanEpochMs]. A job still decoding keeps modifying its file, so it is
 * kept. Returns how many were removed. Android calls this at startup; desktop has no caller yet.
 */
fun sweepOrphanPcmSpill(
    olderThanEpochMs: Long,
    root: ModelStoreDir = defaultModelStoreRoot(),
): Int =
    root.resolve("tmp").takeIf { it.isDirectory() }?.listChildren().orEmpty()
        .filter { it.name.startsWith("pcm-") }
        .filter { newestChangeMillis(it) < olderThanEpochMs }
        .count { runCatching { it.deleteRecursively() }; !it.exists() }

/** The startup sweep: the models folder, and the default root earlier versions spilled under. */
fun sweepOrphanPcmSpill(olderThanEpochMs: Long, modelsRoot: ModelStoreDir, defaultRoot: ModelStoreDir): Int =
    sweepOrphanPcmSpill(olderThanEpochMs, defaultRoot) + sweepOrphanPcmSpill(olderThanEpochMs, modelsRoot)

/**
 * Removes every spilled PCM dir, whatever its age, for "Wipe all data". Only safe once no job can be decoding.
 * False if some remain.
 */
fun deleteAllPcmSpill(root: ModelStoreDir = defaultModelStoreRoot()): Boolean =
    root.resolve("tmp").takeIf { it.isDirectory() }?.listChildren().orEmpty()
        .filter { it.name.startsWith("pcm-") }
        .map { runCatching { it.deleteRecursively() }; !it.exists() }
        .all { it }

private fun newestChangeMillis(dir: ModelStoreDir): Long =
    maxOf(dir.lastModifiedMillis(), dir.walkFiles().maxOfOrNull { it.lastModifiedMillis() } ?: 0L)

/**
 * End-to-end job: decode → transcribe → diarize → markdown transcript → summarize → DB.
 */
class RecordingProcessor(
    private val aiRouter: AiTaskRouter,
    private val repository: VelumRepository,
    private val settings: SettingsRepository,
    private val deleteFile: (String) -> Unit = { path ->
        runCatching { ModelStoreDir(path).deleteRecursively() }
    },
    private val thermal: ThermalPolicy = NoOpThermalPolicy,
    private val opusDecoder: () -> OpusDecoder = ::createOpusDecoder,
    private val voiceProfiles: dev.velum.ai.local.VoiceProfileStore? = null,
    private val wipeGate: WipeGate = WipeGate(),
    /** Where decoded audio spills, under `tmp/`. The wipe and the startup sweep look here. */
    val pcmSpillRoot: ModelStoreDir = ModelStoreDir(defaultModelStoreRoot().absolutePath),
    private val chatGptOAuthStore: ChatGptOAuthStore? = null,
) {
    private data class Admission(val deleting: Set<String> = emptySet(), val runs: Map<String, Set<Deferred<*>>> = emptyMap())
    private val admission = MutableStateFlow(Admission())

    fun beginDeletion(recordingId: String): Boolean {
        while (true) {
            val current = admission.value
            if (recordingId in current.deleting) return false
            if (admission.compareAndSet(current, current.copy(deleting = current.deleting + recordingId))) return true
        }
    }

    fun endDeletion(recordingId: String) {
        admission.update { it.copy(deleting = it.deleting - recordingId) }
    }
    fun isDeleting(recordingId: String): Boolean = recordingId in admission.value.deleting

    suspend fun canSchedule(recordingId: String): Boolean =
        !isDeleting(recordingId) && repository.getRecording(recordingId) != null

    private val nextRun = MutableStateFlow(0L)
    private val activeRuns = MutableStateFlow<Map<String, Long>>(emptyMap())
    private val statusLock = Mutex()

    /** A wipe cancels the run and refuses new ones, so nothing is written while the data goes. */
    fun process(
        recordingId: String,
        templateId: String? = null,
        retranscribe: Boolean = true,
        apiModelOverride: ApiModelOverride? = null,
    ): Flow<JobProgress> = channelFlow {
        val run = async(start = CoroutineStart.LAZY) {
            wipeGate.guard {
                runProcess(recordingId, templateId, retranscribe, apiModelOverride).collect { send(it) }
            }
        }
        // Registration and deletion admission share one CAS, so a delete sees every accepted run.
        while (true) {
            val current = admission.value
            if (recordingId in current.deleting) {
                run.cancel()
                return@channelFlow
            }
            val next = current.copy(runs = current.runs + (recordingId to (current.runs[recordingId].orEmpty() + run)))
            if (admission.compareAndSet(current, next)) break
        }
        run.invokeOnCompletion {
            admission.update { current ->
                val left = current.runs[recordingId].orEmpty() - run
                current.copy(runs = if (left.isEmpty()) current.runs - recordingId else current.runs + (recordingId to left))
            }
        }
        try {
            run.await()
        } catch (stopped: RunStopped) {
            // The recording is being deleted: the flow just ends, its collector is not cancelled.
            ensureActive()
        }
    }.buffer(Channel.RENDEZVOUS)

    /**
     * Stops every run of [recordingId] and waits up to [timeout], so each removes its temp files before the recording
     * is deleted. False if one had not stopped by then; it can write nothing once the row is gone.
     */
    suspend fun stopRuns(recordingId: String, timeout: Duration): Boolean {
        val stopping = admission.value.runs[recordingId].orEmpty()
        stopping.forEach { it.cancel(RunStopped()) }
        return withTimeoutOrNull(timeout) { stopping.forEach { it.join() } } != null
    }

    private fun runProcess(
        recordingId: String,
        templateId: String?,
        retranscribe: Boolean,
        apiModelOverride: ApiModelOverride?,
    ): Flow<JobProgress> = flow {
        emit(JobProgress.Running(0.05f, "Starting"))
        // A job queued before a wipe can run after it: with the row gone, record nothing about it.
        val prior = repository.getRecording(recordingId)
        if (prior == null) {
            emit(JobProgress.Failed("Recording not found: $recordingId"))
            return@flow
        }
        val priorStatus = prior.status
        // Per-run token: only the newest run of a recording may restore its status when cancelled (see the handler).
        val run = nextRun.updateAndGet { it + 1 }

        try {
            // Token and "generating" are published together, under the lock every status write of a run takes.
            statusLock.withLock {
                activeRuns.update { it + (recordingId to run) }
                repository.setProcessingError(recordingId, null)
                repository.updateStatus(recordingId, "generating")
            }
            val recording = repository.getRecording(recordingId)
                ?: throw IllegalArgumentException("Recording not found: $recordingId")
            val cfg = settings.settings.value

            val filename: String
            val sampleRate: Int
            var wavChannels = 1
            val localPath = recording.local_path
            val job = currentCoroutineContext()[Job]
            val spillRoot = pcmSpillRoot
                .resolve("tmp")
                .resolve("pcm-$recordingId-$run-${kotlin.random.Random.nextLong().toString(16)}")
            var pcmBuffer: PcmAudioBuffer = PcmAudioBuffer.Memory(ByteArray(0))
            var truncatedAudio = false
            try {
            // Summary-only runs (change template) use the stored transcript; audio is not needed.
            if (retranscribe && !localPath.isNullOrBlank()) {
                emit(JobProgress.Running(0.1f, "Decoding audio"))
                awaitThermalGate { emit(it) }
                filename = localPath.substringAfterLast('/')
                spillRoot.createDirectories()
                val pcmFile = spillRoot.resolve("pcm.s16le")
                val oggByExt = filename.endsWith(".ogg", ignoreCase = true) ||
                    filename.endsWith(".opus", ignoreCase = true)
                val wavByExt = filename.endsWith(".wav", ignoreCase = true)
                val src = ModelStoreDir(localPath)
                // Path-free: a missing file's own exception carries the absolute path into the saved error.
                require(src.exists()) { AUDIO_FILE_MISSING_MESSAGE }
                val fileLen = src.length()
                // An unknown extension is sniffed from its first bytes, never read whole: the container decides.
                val sniffed = if (oggByExt || wavByExt) {
                    ByteArray(0)
                } else {
                    src.readRange(0, fileLen.coerceAtMost(SNIFF_BYTES.toLong()).toInt())
                }
                val isOgg = oggByExt || (!wavByExt && looksLikeOgg(sniffed))
                val isWav = !isOgg && (wavByExt || looksLikeWav(sniffed))
                if (isOgg) {
                    // Stream Ogg pages from disk — never hold full Ogg or PCM on the heap.
                    val meta = opusDecoder().decodePathToPcmFile(localPath, pcmFile) { job?.ensureActive() }
                    sampleRate = meta.sampleRateHz
                    pcmBuffer = PcmAudioBuffer.fromExistingFile(pcmFile, meta.sizeBytes)
                    if (meta.truncated) {
                        truncatedAudio = true
                        emit(JobProgress.Running(0.2f, TRUNCATED_AUDIO_MESSAGE))
                    }
                } else if (isWav) {
                    // Stream WAV from disk: walk the chunk headers on disk (8 bytes each), then copy PCM slices.
                    val head = src.readRange(0, fileLen.coerceAtMost(12L).toInt())
                    if (!looksLikeWav(head)) {
                        // No path in the message. RF64 and other RIFF flavours are named, anything else is generic.
                        throw IllegalArgumentException(unsupportedAudioMessage(unsupportedContainer(head) ?: "not a WAV file"))
                    }
                    val allowStereoMeeting = recording.source == DualChannelMeetingPipeline.DUAL_CHANNEL_MEETING_SOURCE
                    val header = locateWavPcmHeader(src, fileLen, allowStereoMeeting = allowStereoMeeting) { job?.ensureActive() }
                    // No data chunk, or an empty one: reading the file as PCM would give a noise transcript and a
                    // "successful" job, and an old transcript must not be reused silently.
                    require(header.dataStart >= 0 && header.dataSize > 0) { WAV_NO_DATA_MESSAGE }
                    sampleRate = header.sampleRateHz
                    wavChannels = header.channels
                    val pcmStart = header.dataStart
                    val pcmLen = header.dataSize
                    requireSpillable(pcmLen) // before copying: a too-large file must not fill the disk first
                    copyFileRangeToPcm(src, pcmStart, pcmLen, pcmFile) { job?.ensureActive() }
                    pcmBuffer = PcmAudioBuffer.fromExistingFile(pcmFile, pcmLen)
                } else {
                    // Not Ogg or WAV. A known container that is not supported here must not be read as PCM: that
                    // would give a noise transcript with no error. Anything else is raw 16 kHz mono PCM.
                    unsupportedContainer(sniffed)?.let { throw IllegalArgumentException(unsupportedAudioMessage(it)) }
                    sampleRate = 16_000
                    // An empty file must not fall through to "reuse the existing transcript" as if it were fine.
                    require(fileLen > 0) { AUDIO_FILE_EMPTY_MESSAGE }
                    requireSpillable(fileLen)
                    copyFileRangeToPcm(src, 0L, fileLen, pcmFile) { job?.ensureActive() }
                    pcmBuffer = PcmAudioBuffer.fromExistingFile(pcmFile, fileLen)
                }
                // Persist (or clear) the stable warning code so the UI can show it after the job ends.
                // A device CRC mismatch recorded at download time cannot be rederived, so it is never cleared here.
                // Re-read: the row may have changed since the snapshot taken when the job started.
                val currentWarning = repository.getRecording(recordingId)?.processing_warning
                val warning = when {
                    currentWarning == ProcessingWarning.DEVICE_CRC_MISMATCH -> ProcessingWarning.DEVICE_CRC_MISMATCH
                    truncatedAudio -> ProcessingWarning.TRUNCATED_AUDIO
                    else -> null
                }
                repository.setProcessingWarning(recordingId, warning)
            } else {
                // Demo / seed rows have no audio file — keep existing transcript path for summary-only.
                filename = "missing.ogg"
                sampleRate = 16_000
            }

            val prefs = settings.preferences.value
            val personalization = repository.personalizationPromptFragment(
                includeMemory = prefs.useSavedMemory,
            )

            val (storedTranscript, storedMarkers) = TranscriptFormatter.splitMarkers(recording.transcript.orEmpty())
            var transcriptMarkdown = storedTranscript
            if (!retranscribe && transcriptMarkdown.isBlank()) {
                throw IllegalStateException(NO_TRANSCRIPT_TO_SUMMARIZE_MESSAGE)
            }
            if (retranscribe) {
                if (pcmBuffer.sizeBytes <= 0L) {
                    if (transcriptMarkdown.isBlank()) {
                        throw IllegalStateException(
                            NO_AUDIO_OR_TRANSCRIPT_MESSAGE,
                        )
                    }
                    emit(JobProgress.Running(0.35f, "Using existing transcript (no audio file)"))
                } else {
                    // Named rows plus an unavailable voice key means this rerun would end in SpeakerNamesUnavailable
                    // after the (possibly billed) transcription; fail first.
                    if (cfg.diarizationMode == ComputeMode.Local &&
                        repository.getSpeakers(recordingId).any { !it.display_name.isNullOrBlank() } &&
                        !aiRouter.diarizer().speakerNamingReady(
                            cfg.localDiarizationModelId?.takeIf { it.isNotBlank() } ?: DEFAULT_LOCAL_DIARIZATION_MODEL_ID,
                        )
                    ) {
                        throw SpeakerNamesUnavailableException()
                    }
                    emit(JobProgress.Running(0.25f, "Transcribing"))
                    awaitThermalGate { emit(it) }
                    ensureApiKeyIfNeeded(
                        cfg.transcriptionMode,
                        AiApiTask.Transcription,
                        "transcription",
                        apiModelOverride,
                    )
                    val asr = aiRouter.transcriber()
                    val asrModel = when (cfg.transcriptionMode) {
                        ComputeMode.Local -> requiredLocalAsrModelId(cfg)
                        ComputeMode.Api -> ""
                    }
                    if (wavChannels == 2 && recording.source == DualChannelMeetingPipeline.DUAL_CHANNEL_MEETING_SOURCE) {
                        val stereoBytes = pcmBuffer.asFullArrayOrNull()
                            ?: pcmBuffer.slice(0, pcmBuffer.sizeBytes.coerceAtMost(DIARIZATION_MAX_BYTES.toLong() * 2).toInt())
                        val split = DualChannelMeetingPipeline.splitStereoPcm16(stereoBytes)
                        val micTranscription = if (DualChannelMeetingPipeline.hasSpeechEnergy(split.micPcm)) {
                            transcribeWindowed(
                                asr = asr,
                                asrModel = asrModel,
                                filename = "mic-$filename",
                                pcm = PcmAudioBuffer.Memory(split.micPcm),
                                sampleRate = sampleRate,
                                languageHint = cfg.audioLanguage,
                                recordingId = recordingId,
                                initialPrompt = personalization.takeIf { it.isNotBlank() },
                                apiOverride = apiModelOverride,
                            )
                        } else {
                            null
                        }
                        val remoteTranscription = if (DualChannelMeetingPipeline.hasSpeechEnergy(split.remotePcm)) {
                            transcribeWindowed(
                                asr = asr,
                                asrModel = asrModel,
                                filename = "remote-$filename",
                                pcm = PcmAudioBuffer.Memory(split.remotePcm),
                                sampleRate = sampleRate,
                                languageHint = cfg.audioLanguage,
                                recordingId = recordingId,
                                initialPrompt = personalization.takeIf { it.isNotBlank() },
                                apiOverride = apiModelOverride,
                            )
                        } else {
                            null
                        }
                        emit(JobProgress.Running(0.45f, "Diarizing"))
                        awaitThermalGate { emit(it) }
                        ensureApiKeyIfNeeded(
                            cfg.diarizationMode,
                            AiApiTask.Diarization,
                            "diarization",
                            apiModelOverride,
                        )
                        val diar = aiRouter.diarizer()
                        val diarModel = when (cfg.diarizationMode) {
                            ComputeMode.Local ->
                                cfg.localDiarizationModelId?.takeIf { it.isNotBlank() }
                                    ?: DEFAULT_LOCAL_DIARIZATION_MODEL_ID
                            ComputeMode.Api ->
                                settings.resolveApiModel(AiApiTask.Diarization, apiModelOverride).modelId
                        }
                        val remoteDiarization = if (DualChannelMeetingPipeline.hasSpeechEnergy(split.remotePcm)) {
                            try {
                                val diarBytes = split.remotePcm.let {
                                    if (it.size <= DIARIZATION_MAX_BYTES) it else it.copyOf(DIARIZATION_MAX_BYTES)
                                }
                                diar.diarize(
                                    AudioInput(
                                        filename = "remote-$filename",
                                        bytes = diarBytes,
                                        sampleRateHz = sampleRate,
                                        languageHint = cfg.audioLanguage,
                                        recordingId = recordingId,
                                    ),
                                    diarModel,
                                )
                            } catch (_: ModelNotReadyException) {
                                null
                            } catch (_: UnsupportedOperationException) {
                                null
                            }
                        } else {
                            null
                        }
                        val dualMerged = DualChannelMeetingPipeline.mergeChannels(
                            recordingId = recordingId,
                            micTranscription = micTranscription,
                            remoteTranscription = remoteTranscription,
                            remoteDiarization = remoteDiarization,
                        )
                        transcriptMarkdown = dualMerged.transcriptMarkdown
                        if (dualMerged.speakers.isNotEmpty()) voiceProfiles?.dropSpeakerCache(recordingId)
                        repository.updateTranscript(recordingId, listOfNotNull(transcriptMarkdown, storedMarkers).joinToString("\n\n"))
                        if (dualMerged.speakers.isNotEmpty()) {
                            repository.updateSpeakers(recordingId, dualMerged.speakers)
                            if (dualMerged.remoteEmbeddings.isNotEmpty()) {
                                voiceProfiles?.cacheSpeakerEmbeddings(recordingId, dualMerged.remoteEmbeddings)
                            }
                        }
                    } else {
                    val transcription = transcribeWindowed(
                        asr = asr,
                        asrModel = asrModel,
                        filename = filename,
                        pcm = pcmBuffer,
                        sampleRate = sampleRate,
                        languageHint = cfg.audioLanguage,
                        recordingId = recordingId,
                        initialPrompt = personalization.takeIf { it.isNotBlank() },
                        apiOverride = apiModelOverride,
                    )

                    emit(JobProgress.Running(0.45f, "Diarizing"))
                    awaitThermalGate { emit(it) }
                    ensureApiKeyIfNeeded(
                        cfg.diarizationMode,
                        AiApiTask.Diarization,
                        "diarization",
                        apiModelOverride,
                    )
                    val diar = aiRouter.diarizer()
                    val diarModel = when (cfg.diarizationMode) {
                        ComputeMode.Local ->
                            cfg.localDiarizationModelId?.takeIf { it.isNotBlank() }
                                ?: DEFAULT_LOCAL_DIARIZATION_MODEL_ID
                        ComputeMode.Api ->
                            settings.resolveApiModel(AiApiTask.Diarization, apiModelOverride).modelId
                    }
                    val diarization = try {
                        // Prefer in-memory buffer; for spilled PCM diarize a leading window of at most 30 min and at
                        // most DIARIZATION_MAX_BYTES (30 min at 16 kHz mono, so 10 min at 48 kHz): full-buffer
                        // diarizers cannot take multi-hour arrays without OOM.
                        val diarBytes = pcmBuffer.asFullArrayOrNull()
                            ?: pcmBuffer.slice(
                                0,
                                WindowedAsr.pcmWindowBytes(sampleRate, 30 * 60)
                                    .coerceAtMost(DIARIZATION_MAX_BYTES)
                                    .coerceAtMost(pcmBuffer.sizeBytes.toInt()),
                            )
                        diar.diarize(
                            AudioInput(
                                filename = filename,
                                bytes = diarBytes,
                                sampleRateHz = sampleRate,
                                languageHint = cfg.audioLanguage,
                                recordingId = recordingId,
                            ),
                            diarModel,
                        )
                    } catch (_: ModelNotReadyException) {
                        // Optional when local weights missing — keep ASR text.
                        null
                    } catch (_: UnsupportedOperationException) {
                        // API diarization / JVM-without-native — keep ASR text.
                        null
                    }

                    // Without the voice key nothing can be named. A first run goes on with bare labels; a rerun
                    // fails as before so the names the user already typed (and the transcript) stay as they are.
                    if (diarization != null && diarization.speakerNamesUnavailable &&
                        repository.getSpeakers(recordingId).any { !it.display_name.isNullOrBlank() }
                    ) {
                        throw SpeakerNamesUnavailableException()
                    }

                    val mergedSegments = if (diarization != null) {
                        TranscriptFormatter.mergeSpeakerLabels(transcription.segments, diarization)
                    } else {
                        transcription.segments
                    }
                    val withSpeakers = transcription.copy(segments = mergedSegments)
                    transcriptMarkdown = TranscriptFormatter.toMarkdown(withSpeakers, diarization)
                    val newSpeakers = diarization != null && diarization.spans.isNotEmpty()
                    // The transcript carries this run's speaker numbering from the next line on. The cached embeddings
                    // are numbered like the speaker rows, so the previous run's go first: from here until this run's
                    // are cached, a cancel or crash leaves "no cached voice" (nothing to promote), never the old
                    // numbering beside new labels, which could enroll the wrong person's voice.
                    if (newSpeakers) voiceProfiles?.dropSpeakerCache(recordingId)
                    repository.updateTranscript(recordingId, listOfNotNull(transcriptMarkdown, storedMarkers).joinToString("\n\n"))

                    if (diarization != null && newSpeakers) {
                        val bySpeaker = diarization.spans.groupBy { it.speakerId }
                        val speakers = bySpeaker.map { (id, spans) ->
                            val talkMs = spans.sumOf { (it.endMs - it.startMs).coerceAtLeast(0) }
                            VelumRepository.SpeakerUpsert(
                                id = "$recordingId-$id",
                                label = id,
                                displayName = diarization.namedSpeakers[id],
                                talkSeconds = talkMs / 1000,
                            )
                        }
                        repository.updateSpeakers(recordingId, speakers)
                        voiceProfiles?.cacheSpeakerEmbeddings(recordingId, diarization.embeddings)
                    }
                    }
                }
            }

            emit(JobProgress.Running(0.7f, "Summarizing"))
            awaitThermalGate { emit(it) }
            val summaryLang = SummaryLocalization.resolveLanguage(
                outputLanguage = cfg.outputLanguage,
                audioLanguage = cfg.audioLanguage,
            )
            // Exact row first: an edited builtin keeps its id (builtin = 0) and must win over
            // legacy / removed-duplicate alias resolution (#99). When no template was passed,
            // honor the user's preferred default template before falling back to the builtin default.
            val requestedTemplateId = templateId?.takeIf { it.isNotBlank() }
                ?: prefs.defaultTemplateId.takeIf { it.isNotBlank() }
            val exactTemplate = requestedTemplateId?.let { repository.getTemplate(it) }
            val resolvedTemplateId = effectiveTemplateId(exactTemplate?.id, requestedTemplateId)
            val dbTemplate = exactTemplate ?: repository.getTemplate(resolvedTemplateId)
            val catalogEntry = BuiltinTemplateCatalog.get(resolvedTemplateId)
            val baseTemplate = dbTemplate?.system_prompt
                ?: catalogEntry?.systemPrompt
                ?: "Summarize into Overview, Key points, Action items."
            val localizedTemplate = SummaryLocalization.enhanceTemplatePrompt(
                templateId = resolvedTemplateId,
                basePrompt = baseTemplate,
                language = summaryLang,
            )
            val skillsPrompt = AiSkillPromptComposer.compose(
                skills = settings.activeSkillsFor(AiSkillScope.Summary),
                maxChars = if (cfg.summaryMode == ComputeMode.Local) 1_600 else 6_000,
            )
            val templatePrompt = buildString {
                append(localizedTemplate)
                if (personalization.isNotBlank()) {
                    append("\n\n").append(personalization)
                }
                if (prefs.customInstructions.isNotBlank()) {
                    append("\nCustom instructions: ").append(prefs.customInstructions)
                }
                if (prefs.contentFocus.isNotBlank()) {
                    append("\nContent focus: ").append(prefs.contentFocus)
                }
                if (skillsPrompt.isNotBlank()) {
                    append("\n\n").append(skillsPrompt)
                }
            }
            val templateOverride = run {
                val preferredModel = dbTemplate?.preferred_model
                    ?: catalogEntry?.preferredModel
                val preferredProfile = dbTemplate?.preferred_endpoint_profile_id
                    ?: catalogEntry?.preferredEndpointProfileId
                if (preferredModel.isNullOrBlank() && preferredProfile.isNullOrBlank()) {
                    null
                } else {
                    ApiModelOverride(
                        profileId = preferredProfile?.takeIf { it.isNotBlank() },
                        modelId = preferredModel?.takeIf { it.isNotBlank() },
                    )
                }
            }
            // Field-wise merge: AutoFlow profile-only override must not drop template model.
            val summaryOverride = mergeApiOverrides(apiModelOverride, templateOverride)
            ensureApiKeyIfNeeded(
                cfg.summaryMode,
                AiApiTask.Summary,
                "summaries",
                summaryOverride,
            )
            val llm = aiRouter.llm()
            val llmModel = when (cfg.summaryMode) {
                // Blank lets the engine resolve it, as Ask AI does.
                ComputeMode.Local -> cfg.localLlmModelId.orEmpty()
                ComputeMode.Api -> ""
            }
            val summary = summarizeWithMapReduce(
                llmComplete = { req ->
                    llm.complete(
                        req.copy(
                            apiTask = AiApiTask.Summary,
                            apiOverride = summaryOverride,
                        ),
                        llmModel,
                    )
                },
                templatePrompt = templatePrompt,
                transcriptMarkdown = transcriptMarkdown,
                outputLanguage = summaryLang,
            )
            val templateName = dbTemplate?.name
                ?: catalogEntry?.nameEn
                ?: catalogEntry?.namePtBr
                ?: resolvedTemplateId
            val deleteAudio = settings.preferences.value.deleteAudioAfterProcessing && !localPath.isNullOrBlank()
            // The summary, status and audio path are written together and only by the newest run. A replaced run
            // saves nothing: its version would otherwise become the active one over the newer run's.
            val newest = statusLock.withLock {
                (activeRuns.value[recordingId] == run).also {
                    if (it) {
                        repository.saveSummaryVersion(
                            recordingId = recordingId,
                            markdown = summary.text,
                            templateId = resolvedTemplateId,
                            templateName = templateName,
                        )
                        repository.updateStatus(recordingId, "ready")
                        repository.setProcessingError(recordingId, null)
                        if (deleteAudio) repository.clearLocalAudioPath(recordingId)
                        // Finished: a cancel from here on must not restore an earlier status over "ready".
                        activeRuns.update { map -> map - recordingId }
                    }
                }
            }
            if (newest) {
                // The file goes outside the lock; the row no longer points at it.
                if (deleteAudio) {
                    // Delete first: emit is a cancellation point, and a collector that stops here must not leave
                    // the file behind after the row stopped pointing at it.
                    deleteFile(localPath!!)
                    emit(JobProgress.Running(0.95f, "Removed local audio"))
                }
                val successMsg = buildString {
                    append("Processed $recordingId")
                    summary.warning?.let { append(" — ").append(it) }
                }
                emit(JobProgress.Succeeded(successMsg))
            }
            } finally {
                pcmBuffer.close()
                runCatching { spillRoot.deleteRecursively() }
            }
        } catch (t: Throwable) {
            if (t is CancellationException ||
                t is kotlin.coroutines.cancellation.CancellationException
            ) {
                // Cancelled work saved no version; restore the status so notes stay usable (newest run only).
                withContext(NonCancellable) {
                    // A replacement run (AutoFlow's REPLACE) may start before this one unwinds and already own the
                    // row's "generating"; restoring here would write a false "failed" over it. Check and write are one
                    // step under the lock, so the replacement cannot publish between them.
                    statusLock.withLock {
                        if (activeRuns.value[recordingId] != run) return@withLock
                        activeRuns.update { it - recordingId }
                        val current = repository.getRecording(recordingId)
                        // This job set "generating" when it started. "queued" now means a replacing enqueue (AutoFlow's
                        // REPLACE) already took over the row; writing here would race its status and hand its runner
                        // a false terminal "failed".
                        if (current?.status == "queued") return@withLock
                        // A pre-run "generating"/"queued" state is not restorable: it would look stuck forever.
                        val restore = when (priorStatus) {
                            null, "generating", "queued" ->
                                if (current?.summary_markdown.isNullOrBlank()) "failed" else "ready"
                            else -> priorStatus
                        }
                        repository.updateStatus(recordingId, restore)
                    }
                }
                throw t
            }
            // The previous summary and versions are untouched; surface the reason in the UI.
            val reason = if (isOutOfStorage(t)) INSUFFICIENT_STORAGE_MESSAGE else t.message ?: t.toString()
            val newest = statusLock.withLock {
                (activeRuns.value[recordingId] == run).also {
                    if (it) {
                        repository.setProcessingError(recordingId, ApiErrorSanitizer.sanitize(reason))
                        repository.updateStatus(recordingId, "failed")
                    }
                }
            }
            // A replaced run reports nothing: the newer run owns the outcome and its notification.
            if (newest) emit(JobProgress.Failed(reason))
        } finally {
            // Only this run's own token; a newer run's must survive.
            activeRuns.update { if (it[recordingId] == run) it - recordingId else it }
        }
    }

    private suspend fun summarizeWithMapReduce(
        llmComplete: suspend (LlmRequest) -> dev.velum.ai.engine.LlmResult,
        templatePrompt: String,
        transcriptMarkdown: String,
        outputLanguage: String,
    ): dev.velum.ai.engine.LlmResult {
        if (transcriptMarkdown.length <= MAP_REDUCE_CHAR_THRESHOLD) {
            return llmComplete(
                LlmRequest(
                    systemPrompt = templatePrompt,
                    userPrompt = transcriptMarkdown,
                    outputLanguage = outputLanguage,
                ),
            )
        }
        val chunks = chunkText(transcriptMarkdown, MAP_REDUCE_CHUNK_CHARS)
        val partials = chunks.mapIndexed { index, chunk ->
            llmComplete(
                LlmRequest(
                    systemPrompt = SummaryLocalization.mapReduceChunkInstruction(
                        language = outputLanguage,
                        index = index,
                        lastIndex = chunks.lastIndex,
                    ),
                    userPrompt = chunk,
                    outputLanguage = outputLanguage,
                    maxOutputTokens = 512,
                ),
            ).text
        }
        val reduced = llmComplete(
            LlmRequest(
                systemPrompt = templatePrompt,
                userPrompt = partials.joinToString("\n\n---\n\n"),
                outputLanguage = outputLanguage,
            ),
        )
        return reduced.copy(usedMapReduce = true)
    }

    private suspend fun ensureApiKeyIfNeeded(
        mode: ComputeMode,
        apiTask: AiApiTask,
        label: String,
        apiModelOverride: ApiModelOverride? = null,
    ) {
        if (mode != ComputeMode.Api) return
        val resolved = settings.resolveApiModel(apiTask, apiModelOverride)
        if (resolved.protocol == ApiProtocolMode.ChatGptOAuth) {
            val signedIn = chatGptOAuthStore?.load()?.isSignedIn == true
            if (!signedIn) {
                throw MissingApiKeyException(
                    "Sign in with ChatGPT in Settings → AI provider first.",
                )
            }
            return
        }
        val key = settings.getProfileApiKey(resolved.profileId)
        if (key.isNullOrBlank() && !AiBaseUrl.isLoopback(resolved.baseUrl)) {
            throw MissingApiKeyException(
                "API key required for $label. Add your OpenAI-compatible key in Settings → AI provider.",
            )
        }
    }

    private suspend fun awaitThermalGate(emit: suspend (JobProgress) -> Unit) {
        if (!thermal.isHot()) return
        emit(JobProgress.PausedThermal("Device thermal status severe/critical — pausing AI work"))
        thermal.awaitCool { message ->
            emit(JobProgress.PausedThermal(message))
        }
    }

    private suspend fun transcribeWindowed(
        asr: Transcriber,
        asrModel: String,
        filename: String,
        pcm: PcmAudioBuffer,
        sampleRate: Int,
        languageHint: String?,
        recordingId: String,
        initialPrompt: String?,
        apiOverride: ApiModelOverride? = null,
    ): TranscriptionResult {
        val total = pcm.sizeBytes.toInt().coerceAtLeast(0)
        val windows = WindowedAsr.windows(total, sampleRate)
        if (windows.size <= 1) {
            val bytes = pcm.asFullArrayOrNull() ?: pcm.slice(0, total)
            return withWindowSegment(
                asr.transcribe(
                    AudioInput(
                        filename = filename,
                        bytes = bytes,
                        sampleRateHz = sampleRate,
                        languageHint = languageHint,
                        recordingId = recordingId,
                        initialPrompt = initialPrompt,
                        apiOverride = apiOverride,
                    ),
                    asrModel,
                ),
                pcmDurationMs(bytes.size, sampleRate),
            )
        }
        val parts = ArrayList<TranscriptionResult>(windows.size)
        val starts = ArrayList<Long>(windows.size)
        for (w in windows) {
            thermal.awaitCool { }
            val slice = pcm.slice(w.startByte, w.endByte)
            parts += withWindowSegment(
                asr.transcribe(
                    AudioInput(
                        filename = filename,
                        bytes = slice,
                        sampleRateHz = sampleRate,
                        languageHint = languageHint,
                        recordingId = recordingId,
                        initialPrompt = if (parts.isEmpty()) initialPrompt else null,
                        apiOverride = apiOverride,
                    ),
                    asrModel,
                ),
                pcmDurationMs(slice.size, sampleRate),
            )
            starts += w.startMs
        }
        return WindowedAsr.mergeWindowResults(parts, starts)
    }

    /**
     * API transcription returns text only. Without a segment the diarization could not be applied and the transcript
     * had no timestamps (Ask's citations all said 0:00); one window-long segment gives it what the local engines'
     * window results already have.
     */
    private fun withWindowSegment(result: TranscriptionResult, durationMs: Long): TranscriptionResult =
        // A provider that labelled speakers itself ("Speaker 1: ...") keeps its text path and labels.
        if (result.segments.isNotEmpty() || result.text.isBlank() || PROVIDER_SPEAKER_LINE.containsMatchIn(result.text)) {
            result
        } else {
            result.copy(segments = listOf(dev.velum.ai.engine.TranscriptSegment(0L, durationMs, result.text.trim())))
        }

    private fun pcmDurationMs(bytes: Int, sampleRate: Int): Long =
        if (sampleRate <= 0) 0L else (bytes / 2L) * 1000L / sampleRate

    private fun looksLikeOgg(bytes: ByteArray): Boolean =
        bytes.size >= 4 &&
            bytes[0] == 'O'.code.toByte() &&
            bytes[1] == 'g'.code.toByte() &&
            bytes[2] == 'g'.code.toByte() &&
            bytes[3] == 'S'.code.toByte()

    private fun looksLikeWav(bytes: ByteArray): Boolean =
        bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()


    private data class WavPcmHeader(
        val dataStart: Long,
        /** Bytes of PCM in the data chunk, clamped to the file (-1 if there is no data chunk). */
        val dataSize: Long,
        val sampleRateHz: Int,
        val channels: Int = 1,
    )

    /**
     * Walks the RIFF chunks on disk. Sizes are unsigned 32-bit (read as a signed Int, 0xFFFFFFF8 is -8 and the walk
     * would never advance). A data size past the end of the file is clamped to it. A data size of 0 means "to the end
     * of the file" (a writer that never finished the header) unless another chunk header follows, which makes it an
     * empty data chunk.
     */
    private fun locateWavPcmHeader(
        src: ModelStoreDir,
        fileLength: Long,
        allowStereoMeeting: Boolean = false,
        checkCancelled: () -> Unit,
    ): WavPcmHeader {
        var offset = 12L
        var sampleRate = 16_000
        var wavChannels = 1
        var steps = 0
        while (offset + 8 <= fileLength && steps++ < MAX_WAV_CHUNKS) {
            checkCancelled()
            val head = src.readRange(offset, 8)
            val id = fourCc(head, 0)
            val size = u32le(head, 4).toLong() and 0xFFFF_FFFFL
            val body = offset + 8
            when (id) {
                "fmt " -> if (body + 16 <= fileLength) {
                    val fmt = src.readRange(body, 16)
                    sampleRate = u32le(fmt, 4)
                    // The data is copied as 16-bit mono PCM (or 2-channel stereo for desktop meeting recordings).
                    val format = u16le(fmt, 0)
                    val channels = u16le(fmt, 2)
                    val bits = u16le(fmt, 14)
                    val channelOk = channels == 1 || (allowStereoMeeting && channels == 2)
                    if ((format != WAVE_FORMAT_PCM && format != WAVE_FORMAT_EXTENSIBLE) || !channelOk || bits != 16) {
                        throw IllegalArgumentException(
                            unsupportedAudioMessage("WAV, format $format, $channels channel(s), $bits-bit"),
                        )
                    }
                    wavChannels = channels
                }
                "data" -> {
                    val rest = (fileLength - body).coerceAtLeast(0L)
                    val dataSize = when {
                        size != 0L -> size.coerceAtMost(rest)
                        followedByAChunk(src, body, fileLength) -> 0L
                        else -> rest
                    }
                    return WavPcmHeader(body, dataSize, sampleRate, wavChannels)
                }
            }
            offset = body + size + (size % 2)
        }
        return WavPcmHeader(-1L, -1L, sampleRate, wavChannels)
    }

    /** True when a plausible chunk header (printable id, size inside the file) starts at [at]. */
    private fun followedByAChunk(src: ModelStoreDir, at: Long, fileLength: Long): Boolean {
        if (at + 8 > fileLength) return false
        val head = src.readRange(at, 8)
        val printable = (0 until 4).all { head[it].toInt() in 0x20..0x7E }
        val size = u32le(head, 4).toLong() and 0xFFFF_FFFFL
        return printable && at + 8 + size <= fileLength
    }

    private fun requireSpillable(pcmBytes: Long) =
        require(pcmBytes <= PcmAudioBuffer.MAX_SPILL_BYTES) {
            "Audio is too large to process: $pcmBytes bytes exceeds ${PcmAudioBuffer.MAX_SPILL_BYTES}"
        }

    /** Copy [length] bytes from [src] starting at [start] into [dest] in 256 KiB slices. */
    private fun copyFileRangeToPcm(
        src: ModelStoreDir,
        start: Long,
        length: Long,
        dest: ModelStoreDir,
        checkCancelled: () -> Unit,
    ) {
        dest.writeBytes(ByteArray(0))
        if (length <= 0L) return
        var offset = start
        val end = start + length
        val chunk = 256 * 1024
        while (offset < end) {
            checkCancelled()
            val n = ((end - offset).coerceAtMost(chunk.toLong())).toInt()
            dest.appendBytes(src.readRange(offset, n))
            offset += n
        }
    }

    private fun u32le(bytes: ByteArray, at: Int): Int {
        if (at + 4 > bytes.size) return 0
        return (bytes[at].toInt() and 0xFF) or
            ((bytes[at + 1].toInt() and 0xFF) shl 8) or
            ((bytes[at + 2].toInt() and 0xFF) shl 16) or
            ((bytes[at + 3].toInt() and 0xFF) shl 24)
    }

    private fun u16le(bytes: ByteArray, at: Int): Int =
        (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

    private fun fourCc(bytes: ByteArray, at: Int): String {
        if (at + 4 > bytes.size) return ""
        return buildString(4) {
            append(bytes[at].toInt().toChar())
            append(bytes[at + 1].toInt().toChar())
            append(bytes[at + 2].toInt().toChar())
            append(bytes[at + 3].toInt().toChar())
        }
    }

    companion object {
        /**
         * Legacy name kept for callers/tests: in-memory PCM budget before spill-to-disk.
         * Longer recordings spill to a temp file and are windowed — they no longer hard-fail.
         */
        const val MAX_AUDIO_BYTES: Long = PcmAudioBuffer.IN_MEMORY_BUDGET_BYTES

        /** Rough ~4k tokens; map-reduce when longer. */
        const val MAP_REDUCE_CHAR_THRESHOLD = 12_000
        const val MAP_REDUCE_CHUNK_CHARS = 8_000

        /** Prefer primary fields; fill blanks from secondary (template defaults). */
        internal fun mergeApiOverrides(
            primary: ApiModelOverride?,
            secondary: ApiModelOverride?,
        ): ApiModelOverride? {
            if (primary == null) return secondary
            if (secondary == null) return primary
            return ApiModelOverride(
                profileId = primary.profileId?.takeIf { it.isNotBlank() }
                    ?: secondary.profileId?.takeIf { it.isNotBlank() },
                modelId = primary.modelId?.takeIf { it.isNotBlank() }
                    ?: secondary.modelId?.takeIf { it.isNotBlank() },
            )
        }

        fun chunkText(text: String, chunkChars: Int): List<String> {
            if (text.length <= chunkChars) return listOf(text)
            val chunks = mutableListOf<String>()
            var start = 0
            while (start < text.length) {
                var end = (start + chunkChars).coerceAtMost(text.length)
                if (end < text.length) {
                    val nl = text.lastIndexOf('\n', end)
                    if (nl > start + chunkChars / 2) end = nl + 1
                }
                chunks += text.substring(start, end)
                start = end
            }
            return chunks
        }
    }
}

/** The recording points at an audio file that is no longer there. */
const val AUDIO_FILE_MISSING_MESSAGE = "The audio file for this recording is missing, so it was not processed."

/** The recording's audio file is empty. */
const val AUDIO_FILE_EMPTY_MESSAGE = "The audio file for this recording is empty, so it was not processed."

/** The WAV file has a RIFF/WAVE header but no `data` chunk where one can be read, so it holds no audio to decode. */
const val WAV_NO_DATA_MESSAGE =
    "Unsupported audio format (WAV without audio data). The file looks damaged, so it was not transcribed; " +
        "re-download it from the device or convert it to WAV or Ogg Opus."

/**
 * Upper bound, in bytes, of the one heap array diarization receives: 30 minutes of 16 kHz mono PCM. Seconds alone
 * would let a 48 kHz recording ask for 172.8 MB.
 */
internal const val DIARIZATION_MAX_BYTES: Int = 30 * 60 * 16_000 * 2

/** A transcript line the provider already attributed to a speaker, e.g. "Speaker 2: ..." or "Orador 1: ...". */
private val PROVIDER_SPEAKER_LINE = Regex("""^\s*(Speaker|Orador)\s+\d+\s*:""", RegexOption.MULTILINE)

private const val WAVE_FORMAT_PCM = 1
private const val WAVE_FORMAT_EXTENSIBLE = 0xFFFE

/** Plain error for audio whose container is recognised but not decoded by this path. */
internal fun unsupportedAudioMessage(container: String) =
    "Unsupported audio format ($container). This file is not Ogg Opus, WAV or raw 16 kHz PCM, so it was not transcribed; " +
        "re-download it from the device or convert it to WAV or Ogg Opus."

/**
 * Names a well-known audio container from its first bytes, or null. Only signatures that cannot start raw PCM by
 * accident are used. A bare MP3 or ADTS frame sync is NOT one: `FF FB` is the sample -1025 and `FF F1` is -3585, so
 * header-less MP3 or AAC streams stay as raw PCM here (as before), and only ID3-tagged MP3 is recognised.
 */
internal fun unsupportedContainer(head: ByteArray): String? {
    fun at(i: Int, text: String) = head.size >= i + text.length && text.indices.all { head[i + it] == text[it].code.toByte() }
    fun b(i: Int) = if (head.size > i) head[i].toInt() and 0xFF else -1
    return when {
        at(0, "ID3") -> "MP3"
        at(4, "ftyp") -> "MP4/M4A"
        at(0, "fLaC") -> "FLAC"
        at(0, "#!AMR") -> "AMR"
        at(0, "RF64") -> "RF64"
        at(0, "RIFF") -> "RIFF (not WAVE)"
        head.size >= 4 && b(0) == 0x1A && b(1) == 0x45 && b(2) == 0xDF && b(3) == 0xA3 -> "WebM/Matroska"
        else -> null
    }
}

/** The cause a run is cancelled with when its recording is deleted, told apart from any other cancellation. */
private class RunStopped : CancellationException("The recording is being deleted")
