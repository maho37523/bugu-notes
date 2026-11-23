package com.dspro.android.media

internal object TranscriptChunker {
    const val MAX_CHUNKS = 12
    private const val SINGLE_LIMIT = 8_000
    private const val TARGET = 6_000
    private const val MIN_END = 5_500
    private const val MAX_END = 6_200
    private const val OVERLAP = 200

    fun split(transcript: String, local: Boolean = false): List<String> {
        val limit = if (local) TARGET else SINGLE_LIMIT
        val maxEnd = if (local) TARGET else MAX_END
        if (transcript.length <= limit) return listOf(transcript)
        return buildList {
            var start = 0
            while (start < transcript.length && (local || size < MAX_CHUNKS)) {
                val end = if (transcript.length - start <= maxEnd) transcript.length
                else sentenceEnd(transcript, start, maxEnd)
                add(transcript.substring(start, end))
                if (end == transcript.length) break
                start = safeOffset(transcript, end - OVERLAP)
            }
        }
    }

    fun splitForDistill(transcript: String): List<String> =
        if (transcript.length <= SINGLE_LIMIT) listOf(transcript) else split(transcript, local = true)

    private fun sentenceEnd(text: String, start: Int, maxEnd: Int): Int {
        val target = start + TARGET
        var closest = -1
        for (end in start + MIN_END..start + maxEnd) {
            val mark = text[end - 1]
            if (mark in "。！？\n!?" || mark == '.' && text[end].isWhitespace()) {
                if (closest < 0 || kotlin.math.abs(end - target) < kotlin.math.abs(closest - target)) closest = end
            }
        }
        return if (closest >= 0) closest else safeOffset(text, target)
    }

    private fun safeOffset(text: String, offset: Int): Int =
        if (text[offset].isLowSurrogate() && text[offset - 1].isHighSurrogate()) offset - 1 else offset
}
