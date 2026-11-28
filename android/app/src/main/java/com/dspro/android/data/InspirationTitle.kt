package com.dspro.android.data

import kotlinx.coroutines.withTimeoutOrNull

internal const val NEW_INSPIRATION_TITLE = "灵感对话"
internal val timestampTitle = Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}""")

internal fun cleanInspirationTitle(text: String): String =
    sanitizeAgentText(text).lineSequence().map { it.replace(Regex("""[\p{P}\p{Z}\s]"""), "") }
        .firstOrNull(String::isNotBlank)?.let { line ->
            line.substring(0, line.offsetByCodePoints(0, minOf(12, line.codePointCount(0, line.length))))
        }.orEmpty()

internal suspend fun inspirationTitle(
    question: String, answer: String, generate: suspend (String, String) -> Result<String>,
): String {
    val generated = withTimeoutOrNull(5_000) {
        try {
            generate(question.take(360), answer.take(600)).getOrNull()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }
    return generated?.let(::cleanInspirationTitle)?.takeIf(String::isNotBlank)
        ?: cleanInspirationTitle(question).ifBlank { "灵感笔记" }
}
