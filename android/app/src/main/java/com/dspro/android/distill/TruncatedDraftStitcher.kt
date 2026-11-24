package com.dspro.android.distill

import com.dspro.android.data.DistillCompletion
import com.dspro.android.media.DistillTrace
import kotlin.coroutines.cancellation.CancellationException

internal const val MAX_TRUNCATION_CONTINUATIONS = 2

internal object TruncatedDraftStitcher {
    private val fenceLine = Regex("""^```(?:markdown|md|json)?\s*$""")
    private val politeLead = Regex("""^(?:好的[，,]?|当然[，,]?|续写[：:]?\s*|continue\s*)+""", RegexOption.IGNORE_CASE)

    fun stitchTruncatedContinuation(existing: String, continuation: String): String {
        val trimmed = stripContinuationPrefix(continuation)
        if (trimmed.isEmpty()) return existing
        val maxOverlap = minOf(120, existing.length, trimmed.length)
        for (len in maxOverlap downTo 2) {
            if (existing.regionMatches(existing.length - len, trimmed, 0, len, ignoreCase = false)) {
                return existing + trimmed.substring(len)
            }
        }
        return when {
            existing.endsWith('\n') || trimmed.startsWith('\n') -> existing + trimmed
            existing.isEmpty() -> trimmed
            Character.isWhitespace(existing.last()) || Character.isWhitespace(trimmed.first()) -> existing + trimmed
            else -> "$existing$trimmed"
        }
    }

    fun buildContinuationPrompt(tailAnchor: String): String {
        val anchor = tailAnchor.takeLast(700).trim()
        return """请紧接下列已写正文末尾直接续写，补全剩余要点并自然收尾。
严禁重复已写内容，严禁开场白、元说明或代码围栏。

---已写末尾---
$anchor
---从此处继续---"""
    }

    suspend fun continueReduce(
        initial: DistillCompletion,
        contextSummary: String,
        request: suspend (String) -> DistillCompletion,
    ): DistillCompletion {
        if (!initial.truncated || initial.text.isBlank() || initial.text.trimStart().startsWith("{")) return initial
        var merged = initial.text
        var truncated = true
        repeat(MAX_TRUNCATION_CONTINUATIONS) { round ->
            try {
                val continuationInput = buildString {
                    if (contextSummary.isNotBlank()) {
                        append(contextSummary.trim())
                        append("\n\n")
                    }
                    append(buildContinuationPrompt(merged))
                }
                val next = request(continuationInput)
                if (next.text.isBlank()) return DistillCompletion(merged, truncated = truncated)
                merged = stitchTruncatedContinuation(merged, next.text)
                truncated = next.truncated
                DistillTrace.i(
                    "reduce_continue",
                    mapOf("round" to round + 1, "chars" to merged.length, "truncated" to next.truncated),
                )
                if (!next.truncated) return DistillCompletion(merged, truncated = false)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                DistillTrace.w("reduce_continue", mapOf("round" to round + 1, "error" to (error.message ?: "failed")))
                return DistillCompletion(merged, truncated = true)
            }
        }
        return DistillCompletion(merged, truncated = truncated)
    }

    private fun stripContinuationPrefix(raw: String): String {
        var text = raw.trim()
        val lines = text.lineSequence().toList()
        var index = 0
        while (index < lines.size && (fenceLine.matches(lines[index].trim()) || lines[index].trim().isEmpty())) {
            index++
        }
        text = lines.drop(index).joinToString("\n").trimEnd()
        if (text.endsWith("```")) text = text.removeSuffix("```").trimEnd()
        return politeLead.replaceFirst(text, "").trim()
    }
}