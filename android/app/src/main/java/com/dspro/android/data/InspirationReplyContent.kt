package com.dspro.android.data

/** Parses inspiration assistant citations and cleans reply text before filing or copy. */
internal object InspirationReplyContent {
    private val closedCitation = Regex("""\[\[note:([^|\]\n]+)\|([^\]\n]*)\]\]""")
    private val openCitation = Regex("""\[\[note:[^\]]*""")

    fun purifyForStorage(source: String): String {
        var text = sanitizeAgentText(source)
        text = closedCitation.replace(text) { match ->
            val title = match.groupValues[2].trim().ifBlank { "笔记" }
            "《$title》"
        }
        text = text.replace(openCitation, "")
        return text.lines().joinToString("\n") { it.trimEnd() }.trim()
    }

    fun splitInline(source: String): List<InlinePart> {
        if (!source.contains("[[note:")) return listOf(InlinePart.Prose(source))
        val parts = mutableListOf<InlinePart>()
        var cursor = 0
        while (cursor < source.length) {
            val marker = source.indexOf("[[note:", cursor)
            if (marker < 0) {
                parts += InlinePart.Prose(source.substring(cursor))
                break
            }
            if (marker > cursor) parts += InlinePart.Prose(source.substring(cursor, marker))
            val close = source.indexOf("]]", marker + 7)
            if (close < 0) {
                parts += InlinePart.Prose(fallbackTitle(source.substring(marker + 7)))
                break
            }
            val inner = source.substring(marker + 7, close)
            val pipe = inner.indexOf('|')
            val noteId = (if (pipe >= 0) inner.substring(0, pipe) else inner).trim()
            val title = if (pipe >= 0) inner.substring(pipe + 1).trim() else ""
            parts += when {
                noteId.isBlank() -> InlinePart.Prose(title.ifBlank { fallbackTitle(inner) })
                else -> InlinePart.Citation(noteId, title.ifBlank { "笔记" })
            }
            cursor = close + 2
        }
        return parts.ifEmpty { listOf(InlinePart.Prose("")) }
    }

    private fun fallbackTitle(raw: String): String = raw
        .substringAfter('|', missingDelimiterValue = raw)
        .trim()
        .ifBlank { raw.trim().removePrefix("note:").substringBefore('|').trim() }
        .ifBlank { "笔记" }
}

internal sealed interface InlinePart {
    data class Prose(val text: String) : InlinePart
    data class Citation(val noteId: String, val title: String) : InlinePart
}