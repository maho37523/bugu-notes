package com.dspro.android.media.asr

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToLong

internal object CloudAsrResponseParser {
    fun parse(raw: String, offsetMs: Long, durationMs: Long): List<TranscriptSegment> {
        if (raw.isBlank()) return emptyList()
        val data = raw.trim().removePrefix("\uFEFF")
        val root = when {
            data.startsWith("{") -> JSONObject(data)
            data.startsWith("[") -> JSONObject().put("segments", JSONArray(data))
            data.startsWith("<") -> error("云端返回了网页，无法读取转录稿")
            else -> JSONObject().put("text", data)
        }
        check(!root.has("error") || root.isNull("error")) { "云端转写返回错误，请检查语音转写设置" }
        val result = root.optJSONObject("data") ?: root.optJSONObject("result") ?: root
        val candidates = listOf("segments", "utterances", "chunks").firstNotNullOfOrNull {
            result.optJSONArray(it)?.takeIf { array -> array.length() > 0 }
        }
        val rows = (0 until (candidates?.length() ?: 0)).mapNotNull { candidates?.optJSONObject(it) }
        val useMillis = defaultsToMilliseconds(rows, durationMs, result)
        val labels = linkedMapOf<String, Int>()
        val segments = rows.mapNotNull { row ->
            val text = SenseVoiceTextCleaner.clean(row.value("text") ?: return@mapNotNull null)
            if (text.isEmpty()) return@mapNotNull null
            val start = time(row, "start", useMillis)?.coerceIn(0, durationMs) ?: 0
            val end = time(row, "end", useMillis)?.coerceIn(start, durationMs) ?: durationMs
            val label = (row.value("speaker") ?: row.value("speaker_id"))?.let {
                "说话人${labels.getOrPut(it) { labels.size + 1 }}"
            }
            TranscriptSegment(offsetMs + start, offsetMs + end, text, label)
        }
        return segments.ifEmpty {
            val text = SenseVoiceTextCleaner.clean(result.value("text") ?: root.value("text") ?: "")
            if (text.isBlank()) emptyList() else listOf(TranscriptSegment(offsetMs, offsetMs + durationMs, text))
        }.sortedBy(TranscriptSegment::startMs)
    }

    private fun defaultsToMilliseconds(rows: List<JSONObject>, duration: Long, result: JSONObject): Boolean {
        val unit = result.value("time_unit") ?: result.value("timestamp_unit")
        if (unit != null) return unit.lowercase() in setOf("ms", "millisecond", "milliseconds")
        val times = rows.flatMap { listOfNotNull(it.value("start"), it.value("end")) }
        if (times.isEmpty() || times.any { '.' in it || 'e' in it.lowercase() }) return false
        // Integer seconds also occur. Use the enclosing audio duration to disambiguate them.
        if (result.value("task") == "transcribe" && result.has("duration")) return false
        return times.any { (it.toDoubleOrNull() ?: 0.0) > minOf(60.0, duration / 1000.0 + 0.5) }
    }

    private fun time(row: JSONObject, key: String, useMillis: Boolean): Long? {
        val explicit = row.value("${key}_ms") ?: row.value("${key}Ms")
        val value = (explicit ?: row.value(key))?.toDoubleOrNull()?.takeIf(Double::isFinite) ?: return null
        return (value * if (explicit != null || useMillis) 1 else 1000).roundToLong()
    }

    private fun JSONObject.value(key: String): String? =
        opt(key)?.takeUnless { it == JSONObject.NULL }?.toString()?.trim()?.takeIf(String::isNotEmpty)
}
