package com.dspro.android.media.asr

import com.dspro.android.distill.GeneratedNoteText
import java.util.Locale

internal data class TranscriptSegment(val startMs: Long, val endMs: Long, val text: String, val speaker: String? = null)

internal object SenseVoiceTextCleaner {
    private val whitespace = Regex("""[\s\p{Z}]+""")

    fun clean(text: String): String = GeneratedNoteText.cleanGeneratedBody(text)
        .replace(whitespace, " ").trim().takeIf { it.any(Char::isLetterOrDigit) }.orEmpty()

    fun timestamp(timeMs: Long, totalDurationMs: Long): String {
        val seconds = timeMs.coerceAtLeast(0) / 1000
        return if (totalDurationMs < 3_600_000L) {
            String.format(Locale.ROOT, "[%02d:%02d]", seconds / 60, seconds % 60)
        } else {
            String.format(Locale.ROOT, "[%02d:%02d:%02d]", seconds / 3600, seconds / 60 % 60, seconds % 60)
        }
    }

    fun format(segments: List<TranscriptSegment>, totalDurationMs: Long): String =
        segments.joinToString("\n") { "${timestamp(it.startMs, totalDurationMs)}${it.speaker?.let { speaker -> "[$speaker]" }.orEmpty()} ${it.text}" }
}
