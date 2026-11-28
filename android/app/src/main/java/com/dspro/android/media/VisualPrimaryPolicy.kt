package com.dspro.android.media

internal object VisualPrimaryPolicy {
    const val MAX_SHORT_DURATION_SEC = 600L
    const val MIN_EFFECTIVE_CHARS = 30
    const val MIN_CHARS_PER_MINUTE = 18.0
    const val MIN_FRAMES = 8
    const val MAX_FRAMES = 16
    const val EDGE_MARGIN_MS = 500L

    private val transcriptLinePrefix = Regex("""^\[\d{2,}:\d{2}(?::\d{2})?](?:\[[^]]+])?\s*""")
    private val speechTag = Regex("""<\|[^|>]+\|>""")
    private val punctuationAndSpace = Regex("""[\s\p{Punct}]+""")

    fun effectiveCharCount(transcript: String): Int = transcript.lineSequence().sumOf { line ->
        speechTag.replace(transcriptLinePrefix.replace(line, ""), "")
            .replace(punctuationAndSpace, "")
            .count { char -> char.isLetterOrDigit() || char in '\u4e00'..'\u9fff' }
    }

    fun shouldUseVisualPrimary(durationSeconds: Long, transcript: String): Boolean {
        if (durationSeconds > MAX_SHORT_DURATION_SEC) return false
        val effective = effectiveCharCount(transcript)
        if (effective < MIN_EFFECTIVE_CHARS) return true
        val minutes = durationSeconds.coerceAtLeast(1) / 60.0
        return effective / minutes < MIN_CHARS_PER_MINUTE
    }

    fun planFrameTimestampsMs(durationMs: Long): List<Long> {
        require(durationMs > 0)
        val margin = minOf(EDGE_MARGIN_MS, durationMs / 4)
        val end = (durationMs - margin).coerceAtLeast(margin + 1)
        val span = end - margin
        var step = when {
            durationMs <= 60_000 -> 3_000L
            durationMs <= 180_000 -> 4_000L
            else -> 5_000L
        }
        var count = (span / step + 1).toInt()
        if (count > MAX_FRAMES) {
            count = MAX_FRAMES
            step = span / (MAX_FRAMES - 1).coerceAtLeast(1)
        } else if (count < MIN_FRAMES) {
            step = maxOf(250L, span / (MIN_FRAMES - 1).coerceAtLeast(1))
            count = minOf(MAX_FRAMES, (span / step + 1).toInt())
        }
        return List(count) { index ->
            (margin + index * step).coerceAtMost(end)
        }.distinct().sorted()
    }
}