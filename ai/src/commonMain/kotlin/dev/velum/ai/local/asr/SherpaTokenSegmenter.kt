package dev.velum.ai.local.asr

import dev.velum.ai.engine.TranscriptSegment

/**
 * Splits a Sherpa ASR window's token + timestamp output into utterance-level [TranscriptSegment]s
 * so speaker diarization can attribute turns finer than 30 s windows across Android, macOS, and iOS.
 */
object SherpaTokenSegmenter {
    const val DEFAULT_PAUSE_THRESHOLD_MS: Long = 600L
    const val DEFAULT_MAX_SEGMENT_MS: Long = 10_000L

    private val SENTENCE_ENDERS = setOf('.', '!', '?', '。', '！', '？')
    private val SPECIAL_TOKEN = Regex("^<\\|.*\\|>$|^\\[.*]$")

    fun segment(
        fallbackText: String,
        tokens: List<String>,
        timestampsSeconds: List<Float>,
        pauseThresholdMs: Long = DEFAULT_PAUSE_THRESHOLD_MS,
        maxSegmentDurationMs: Long = DEFAULT_MAX_SEGMENT_MS,
    ): List<TranscriptSegment> {
        val trimmedFallback = fallbackText.trim()
        if (tokens.isEmpty() || timestampsSeconds.isEmpty()) {
            return if (trimmedFallback.isEmpty()) emptyList()
            else listOf(TranscriptSegment(startMs = 0L, endMs = 0L, text = trimmedFallback))
        }
        val count = minOf(tokens.size, timestampsSeconds.size)
        val segments = mutableListOf<TranscriptSegment>()
        val currentText = StringBuilder()
        var segStartMs = -1L
        var lastTokenMs = -1L

        fun flush(endMs: Long) {
            val text = normalizeSpaces(currentText.toString())
            if (text.isNotEmpty() && segStartMs >= 0L) {
                segments += TranscriptSegment(
                    startMs = segStartMs,
                    endMs = endMs.coerceAtLeast(segStartMs),
                    text = text,
                )
            }
            currentText.clear()
            segStartMs = -1L
        }

        for (i in 0 until count) {
            val raw = tokens[i]
            if (raw.isEmpty() || SPECIAL_TOKEN.matches(raw.trim())) continue
            val tsMs = (timestampsSeconds[i] * 1000f).toLong().coerceAtLeast(0L)
            val piece = decodeTokenPiece(raw)
            if (piece.isEmpty()) continue

            val startsNewWord = raw.startsWith('▁') || raw.startsWith('Ġ') || raw.startsWith(' ')
            if (segStartMs >= 0L && lastTokenMs >= 0L) {
                val gapMs = tsMs - lastTokenMs
                val durMs = tsMs - segStartMs
                if (gapMs >= pauseThresholdMs || (startsNewWord && durMs >= maxSegmentDurationMs)) {
                    flush(lastTokenMs)
                }
            }

            if (segStartMs < 0L) {
                segStartMs = tsMs
            }
            currentText.append(piece)
            lastTokenMs = tsMs

            val trimmedPiece = piece.trimEnd()
            if (trimmedPiece.isNotEmpty() && trimmedPiece.last() in SENTENCE_ENDERS) {
                flush(tsMs)
            }
        }
        if (currentText.isNotEmpty() && segStartMs >= 0L) {
            flush(lastTokenMs.coerceAtLeast(segStartMs))
        }

        if (segments.isEmpty()) {
            val startMs = (timestampsSeconds.first() * 1000f).toLong().coerceAtLeast(0L)
            val endMs = (timestampsSeconds.last() * 1000f).toLong().coerceAtLeast(startMs)
            return if (trimmedFallback.isEmpty()) emptyList()
            else listOf(TranscriptSegment(startMs = startMs, endMs = endMs, text = trimmedFallback))
        }
        return segments
    }

    private fun decodeTokenPiece(token: String): String =
        token.replace('▁', ' ').replace('Ġ', ' ')

    private fun normalizeSpaces(raw: String): String =
        raw.trim().replace(Regex("\\s+"), " ")
}
