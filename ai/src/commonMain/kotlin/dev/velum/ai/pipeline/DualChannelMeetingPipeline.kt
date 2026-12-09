package dev.velum.ai.pipeline

import dev.velum.ai.engine.DiarizationResult
import dev.velum.ai.engine.SpeakerSpan
import dev.velum.ai.engine.TranscriptSegment
import dev.velum.ai.engine.TranscriptionResult
import dev.velum.core.data.VelumRepository
import kotlin.math.sqrt

/**
 * Shared KMP dual-channel meeting pipeline (#30, #31).
 *
 * For desktop meeting recordings (`source = "desktop_meeting"`), audio is captured as synchronized
 * 2-channel 16-bit LE PCM:
 *   - Channel 0 (Left): local microphone -> attributed directly to [YOU_SPEAKER_ID] ("You")
 *   - Channel 1 (Right): system/screen audio -> transcribed + diarized into remote speakers
 *
 * Both channels are interleaved chronologically into a single Markdown transcript with accurate
 * per-speaker talk time.
 */
object DualChannelMeetingPipeline {
    const val DUAL_CHANNEL_MEETING_SOURCE: String = "desktop_meeting"
    const val YOU_SPEAKER_ID: String = "You"
    const val DEFAULT_SPEECH_RMS_THRESHOLD: Double = 150.0

    data class SplitChannels(
        val micPcm: ByteArray,
        val remotePcm: ByteArray,
    )

    data class DualChannelMerged(
        val transcriptMarkdown: String,
        val segments: List<TranscriptSegment>,
        val speakers: List<VelumRepository.SpeakerUpsert>,
        val remoteEmbeddings: Map<String, FloatArray>,
    )

    /** Splits interleaved 16-bit LE stereo PCM (L=mic, R=remote) into two mono 16-bit LE buffers. */
    fun splitStereoPcm16(stereoPcm: ByteArray): SplitChannels {
        val frames = stereoPcm.size / 4
        val mic = ByteArray(frames * 2)
        val remote = ByteArray(frames * 2)
        for (i in 0 until frames) {
            val src = i * 4
            val dst = i * 2
            mic[dst] = stereoPcm[src]
            mic[dst + 1] = stereoPcm[src + 1]
            remote[dst] = stereoPcm[src + 2]
            remote[dst + 1] = stereoPcm[src + 3]
        }
        return SplitChannels(micPcm = mic, remotePcm = remote)
    }

    /** True when the 16-bit LE mono PCM buffer has enough RMS energy to contain speech. */
    fun hasSpeechEnergy(
        pcm16Le: ByteArray,
        rmsThreshold: Double = DEFAULT_SPEECH_RMS_THRESHOLD,
    ): Boolean {
        val samples = pcm16Le.size / 2
        if (samples == 0) return false
        var sumSq = 0.0
        for (i in 0 until samples) {
            val lo = pcm16Le[i * 2].toInt() and 0xFF
            val hi = pcm16Le[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toShort().toDouble()
            sumSq += s * s
        }
        return sqrt(sumSq / samples) >= rmsThreshold
    }

    /**
     * Merges local mic ("You") segments with diarized remote segments in strict chronological order,
     * producing Markdown transcript text and per-speaker talk-time rows.
     */
    fun mergeChannels(
        recordingId: String,
        micTranscription: TranscriptionResult?,
        remoteTranscription: TranscriptionResult?,
        remoteDiarization: DiarizationResult?,
        youDisplayName: String = YOU_SPEAKER_ID,
        attendeeHints: List<String> = emptyList(),
    ): DualChannelMerged {
        val micSegments = micTranscription?.segments.orEmpty()
            .filter { it.text.isNotBlank() }
            .map { it.copy(speakerId = YOU_SPEAKER_ID) }

        val rawRemoteSegments = remoteTranscription?.segments.orEmpty()
            .filter { it.text.isNotBlank() }
        val labeledRemote = if (remoteDiarization != null && remoteDiarization.spans.isNotEmpty()) {
            TranscriptFormatter.mergeSpeakerLabels(rawRemoteSegments, remoteDiarization)
                .map { seg ->
                    val id = seg.speakerId?.takeIf { it.isNotBlank() && it != YOU_SPEAKER_ID } ?: "Speaker 1"
                    seg.copy(speakerId = id)
                }
        } else {
            rawRemoteSegments.map { it.copy(speakerId = "Speaker 1") }
        }

        val combined = (micSegments + labeledRemote)
            .sortedWith(compareBy<TranscriptSegment> { it.startMs }.thenBy { it.endMs })

        // Build named speaker map: "You" + remote diarization names + optional attendee hints.
        val namedSpeakers = linkedMapOf<String, String>()
        if (micSegments.isNotEmpty()) {
            namedSpeakers[YOU_SPEAKER_ID] = youDisplayName
        }
        val remoteIds = linkedSetOf<String>()
        remoteDiarization?.spans?.forEach { if (it.speakerId != YOU_SPEAKER_ID) remoteIds += it.speakerId }
        labeledRemote.forEach { it.speakerId?.let { id -> if (id != YOU_SPEAKER_ID) remoteIds += id } }

        val alreadyNamed = remoteDiarization?.namedSpeakers?.values
            ?.map { it.trim().lowercase() }
            ?.toSet()
            .orEmpty()
        val hintsQueue = ArrayDeque(
            attendeeHints.filter { hint ->
                hint.isNotBlank() &&
                    !hint.equals(youDisplayName, ignoreCase = true) &&
                    hint.trim().lowercase() !in alreadyNamed
            },
        )
        val unnamedRemoteIds = remoteIds.filter { id ->
            remoteDiarization?.namedSpeakers?.get(id).isNullOrBlank()
        }
        for (id in remoteIds) {
            val matched = remoteDiarization?.namedSpeakers?.get(id)?.takeIf { it.isNotBlank() }
            if (matched != null) {
                namedSpeakers[id] = matched
            } else if (hintsQueue.isNotEmpty() && unnamedRemoteIds.size <= hintsQueue.size + (unnamedRemoteIds.indexOf(id).coerceAtLeast(0))) {
                namedSpeakers[id] = hintsQueue.removeFirst()
            }
        }

        val mergedDiarization = DiarizationResult(
            spans = buildList {
                micSegments.forEach { add(SpeakerSpan(YOU_SPEAKER_ID, it.startMs, it.endMs)) }
                if (remoteDiarization != null && remoteDiarization.spans.isNotEmpty()) {
                    addAll(remoteDiarization.spans.filter { it.speakerId != YOU_SPEAKER_ID })
                } else {
                    labeledRemote.forEach { seg ->
                        add(SpeakerSpan(seg.speakerId ?: "Speaker 1", seg.startMs, seg.endMs))
                    }
                }
            },
            namedSpeakers = namedSpeakers,
            embeddings = remoteDiarization?.embeddings.orEmpty(),
            engineId = remoteDiarization?.engineId ?: "dual-channel",
            modelId = remoteDiarization?.modelId ?: "dual-channel",
        )

        val mergedResult = TranscriptionResult(
            text = combined.joinToString(" ") { it.text.trim() },
            segments = combined,
            detectedLanguage = remoteTranscription?.detectedLanguage ?: micTranscription?.detectedLanguage,
            engineId = remoteTranscription?.engineId ?: micTranscription?.engineId ?: "dual-channel",
            modelId = remoteTranscription?.modelId ?: micTranscription?.modelId ?: "dual-channel",
        )
        val markdown = TranscriptFormatter.toMarkdown(mergedResult, mergedDiarization)

        val talkBySpeaker = linkedMapOf<String, Long>()
        for (span in mergedDiarization.spans) {
            val dur = (span.endMs - span.startMs).coerceAtLeast(0L)
            talkBySpeaker[span.speakerId] = (talkBySpeaker[span.speakerId] ?: 0L) + dur
        }
        val speakers = talkBySpeaker.map { (id, ms) ->
            VelumRepository.SpeakerUpsert(
                id = "$recordingId-$id",
                label = id,
                displayName = namedSpeakers[id],
                talkSeconds = ms / 1000L,
            )
        }

        return DualChannelMerged(
            transcriptMarkdown = markdown,
            segments = combined,
            speakers = speakers,
            remoteEmbeddings = remoteDiarization?.embeddings.orEmpty(),
        )
    }
}
