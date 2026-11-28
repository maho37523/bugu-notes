package com.dspro.android.data.notes

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

data class TranscriptSegmentMs(val startMs: Long, val endMs: Long, val text: String)

data class TranscriptDisplayBlock(
    val startMs: Long?,
    val text: String,
    val blockIndex: Int,
)

data class TranscriptSearchMatch(val blockIndex: Int, val start: Int, val end: Int)

data class TranscriptSearchResult(val matches: List<TranscriptSearchMatch>, val total: Int)

object TranscriptCodec {
    private fun jsonLong(row: JSONObject, key: String, fallback: Long = 0L): Long {
        if (!row.has(key)) return fallback
        return when (val value = row.get(key)) {
            is Number -> value.toLong()
            is String -> value.toLongOrNull() ?: fallback
            else -> fallback
        }
    }
    private val asrTag = Regex("""<\|[^|]+\|>""")
    private val harnessCall = Regex("""<harness_call>[\s\S]*?</harness_call>""", RegexOption.IGNORE_CASE)
    private val noteRef = Regex("""\[\[note:[^\]]+]]""")
    private val lineTimestamp = Regex("""^\[(\d{2}):(\d{2})(?::(\d{2}))?\]""")

    fun sanitizeTranscriptText(raw: String): String = raw
        .replace(harnessCall, "")
        .replace(noteRef, "")
        .replace(asrTag, "")
        .lines()
        .joinToString("\n") { line ->
            line.replace(Regex("""\s+"""), " ").trim()
        }
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()

    fun encodeSegments(segments: List<TranscriptSegmentMs>): String? {
        if (segments.isEmpty()) return null
        val rows = JSONArray()
        for (segment in segments) {
            rows.put(
                JSONObject()
                    .put("startMs", segment.startMs)
                    .put("endMs", segment.endMs)
                    .put("text", segment.text),
            )
        }
        return rows.toString()
    }

    fun decodeSegments(json: String?): List<TranscriptSegmentMs> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val rows = JSONArray(json)
            buildList {
                for (index in 0 until rows.length()) {
                    val row = rows.optJSONObject(index) ?: continue
                    val text = row.optString("text", "").trim()
                    if (text.isEmpty()) continue
                    val startMs = jsonLong(row, "startMs")
                    val endMs = if (row.has("endMs")) jsonLong(row, "endMs") else startMs
                    add(TranscriptSegmentMs(startMs = startMs, endMs = endMs, text = text))
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseTimestampedLines(text: String): Pair<List<TranscriptSegmentMs>, String> {
        val segments = mutableListOf<TranscriptSegmentMs>()
        val plain = StringBuilder()
        for (line in sanitizeTranscriptText(text).lines()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                if (plain.isNotEmpty()) plain.append('\n')
                continue
            }
            val match = lineTimestamp.find(trimmed)
            if (match != null) {
                val hours = match.groupValues[3].toIntOrNull()
                val minutes = match.groupValues[1].toInt()
                val seconds = match.groupValues[2].toInt()
                val startMs = if (hours != null) {
                    ((hours * 3600L) + minutes * 60L + seconds) * 1000L
                } else {
                    (minutes * 60L + seconds) * 1000L
                }
                val body = sanitizeTranscriptText(trimmed.substring(match.range.last + 1))
                    .replace(Regex("""^\[[^\]]+]\s*"""), "").trim()
                if (body.isNotEmpty()) {
                    segments += TranscriptSegmentMs(startMs, startMs + 1_000, body)
                    plain.append(body).append('\n')
                }
            } else if (trimmed.isNotBlank()) {
                plain.append(trimmed).append('\n')
            }
        }
        return segments to plain.toString().trim()
    }

    fun formatTimestamp(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000).toInt()
        return if (totalSeconds < 3600) {
            String.format(Locale.ROOT, "%02d:%02d", totalSeconds / 60, totalSeconds % 60)
        } else {
            String.format(Locale.ROOT, "%02d:%02d:%02d", totalSeconds / 3600, totalSeconds / 60 % 60, totalSeconds % 60)
        }
    }

    fun buildDisplayBlocks(
        rawText: String,
        segmentsJson: String?,
        maxChunkChars: Int = 420,
    ): List<TranscriptDisplayBlock> {
        val segments = decodeSegments(segmentsJson).ifEmpty { parseTimestampedLines(rawText).first }
        if (segments.isNotEmpty()) {
            return segments.mapIndexed { index, segment ->
                TranscriptDisplayBlock(segment.startMs, segment.text, index)
            }
        }
        val text = sanitizeTranscriptText(rawText)
        if (text.isEmpty()) return emptyList()
        val paragraphs = text.split(Regex("""\n\s*\n""")).map { it.trim() }.filter { it.isNotEmpty() }
        val blocks = mutableListOf<TranscriptDisplayBlock>()
        var index = 0
        for (paragraph in paragraphs) {
            var start = 0
            while (start < paragraph.length) {
                val end = (start + maxChunkChars).coerceAtMost(paragraph.length)
                var cut = end
                if (end < paragraph.length) {
                    val slice = paragraph.substring(start, end)
                    val lastBreak = slice.lastIndexOfAny(charArrayOf('。', '！', '？', '.', '!', '?', '\n'))
                    if (lastBreak > maxChunkChars / 3) cut = start + lastBreak + 1
                }
                val chunk = paragraph.substring(start, cut.coerceAtMost(paragraph.length)).trim()
                if (chunk.isNotEmpty()) blocks += TranscriptDisplayBlock(null, chunk, index++)
                start = cut.coerceAtLeast(start + 1)
            }
        }
        return if (blocks.isEmpty()) listOf(TranscriptDisplayBlock(null, text, 0)) else blocks
    }

    fun findSearchMatches(blocks: List<TranscriptDisplayBlock>, query: String): TranscriptSearchResult {
        val needle = query.trim()
        if (needle.isEmpty()) return TranscriptSearchResult(emptyList(), 0)
        val lowered = needle.lowercase(Locale.ROOT)
        val matches = mutableListOf<TranscriptSearchMatch>()
        for (block in blocks) {
            val haystack = block.text.lowercase(Locale.ROOT)
            var from = 0
            while (from < haystack.length) {
                val at = haystack.indexOf(lowered, from)
                if (at < 0) break
                val end = (at + lowered.length).coerceAtMost(block.text.length)
                matches += TranscriptSearchMatch(block.blockIndex, at, end)
                from = at + 1
            }
        }
        return TranscriptSearchResult(matches, matches.size)
    }
}