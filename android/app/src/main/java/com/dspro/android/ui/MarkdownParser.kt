package com.dspro.android.ui

import com.dspro.android.data.notes.NoteAttachmentMarkdown

/** Shared block scan for preview and the source editor. Source text remains canonical. */
internal sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Bullet(val marker: String, val text: String) : MdBlock
    data class Code(val text: String, val language: String? = null) : MdBlock
    data class Quote(val text: String) : MdBlock
    data class Table(val header: List<String>, val alignments: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock
    data class Gap(val count: Int = 1) : MdBlock
}

internal object MarkdownParser {
    private val ordered = Regex("^[ \\t]*(\\d{1,9}[.)])\\s+")
    private val unordered = Regex("^([ \\t]*)([-*+])\\s+")

    fun headingLevel(line: String): Int? {
        val match = Regex("^ {0,3}(#{1,6})\\s+").find(line) ?: return null
        return match.groupValues[1].length
    }
    fun orderedPrefix(line: String): Int? = ordered.find(line)?.range?.last?.plus(1)
    fun unorderedPrefix(line: String): Int? = unordered.find(line)?.range?.last?.plus(1)
    fun quotePrefix(line: String): Int? = line.takeWhile { it == ' ' || it == '\t' }.length
        .takeIf { it <= 3 && line.drop(it).startsWith("> ") }?.plus(2)
    fun isIndentedCode(line: String): Boolean = NoteAttachmentMarkdown.isIndentedCode(line)

    fun blocks(source: String, preserveLineBreaks: Boolean = false): List<MdBlock> {
        val lines = source.replace("\r\n", "\n").replace('\r', '\n').lines()
        val out = mutableListOf<MdBlock>()
        var i = 0
        fun gap() { if (out.isNotEmpty()) {
            val last = out.lastOrNull()
            if (last !is MdBlock.Gap) out.add(MdBlock.Gap(0))
        } }
        fun blankGap() { if (out.isNotEmpty()) {
            val last = out.lastOrNull()
            if (last is MdBlock.Gap) out[out.lastIndex] = last.copy(count = last.count + 1)
            else out.add(MdBlock.Gap(1))
        } }
        while (i < lines.size) {
            val line = lines[i]
            val opening = NoteAttachmentMarkdown.fence(line)
            when {
                line.isBlank() -> { blankGap(); i++ }
                opening != null -> {
                    val code = StringBuilder(); var hasCodeLine = false; i++
                    while (i < lines.size) {
                        val closing = NoteAttachmentMarkdown.fence(lines[i])
                        if (closing?.first == opening.first && closing.second >= opening.second &&
                            lines[i].dropWhile { it == ' ' || it == '\t' }.drop(closing.second).isBlank()) { i++; break }
                        if (hasCodeLine) code.append('\n')
                        code.append(lines[i++]); hasCodeLine = true
                    }
                    val language = line.trimStart().drop(opening.second).trimStart()
                        .takeWhile { !it.isWhitespace() }.take(40).ifBlank { null }
                    gap(); out.add(MdBlock.Code(code.toString(), language)); gap()
                }
                isIndentedCode(line) -> {
                    val code = StringBuilder(); var hasCodeLine = false
                    while (i < lines.size && (isIndentedCode(lines[i]) || lines[i].isBlank())) {
                        if (hasCodeLine) code.append('\n')
                        code.append(if (lines[i].startsWith("\t")) lines[i].drop(1) else lines[i].drop(4)); i++
                        hasCodeLine = true
                    }
                    gap(); out.add(MdBlock.Code(code.toString())); gap()
                }
                i + 1 < lines.size && tableCells(line).size > 1 && tableDelimiter(lines[i + 1]) != null && tableDelimiter(lines[i + 1])!!.size == tableCells(line).size -> {
                    val header = tableCells(line)
                    val align = tableDelimiter(lines[i + 1])!!
                    i += 2
                    val rows = mutableListOf<List<String>>()
                    while (i < lines.size && lines[i].isNotBlank() && lines[i].contains('|')) {
                        rows.add(tableCells(lines[i++]).take(header.size).let { cells -> cells + List((header.size - cells.size).coerceAtLeast(0)) { "" } })
                    }
                    out.add(MdBlock.Table(header, align, rows))
                }
                i + 1 < lines.size && line.isNotBlank() && !unordered.containsMatchIn(line) && !ordered.containsMatchIn(line) && quotePrefix(line) == null && headingLevel(line) == null && Regex("^ {0,3}(=+|-+)[ \t]*$").matches(lines[i + 1]) -> {
                    out.add(MdBlock.Heading(if (lines[i + 1].trim().startsWith('=')) 1 else 2, line)); i += 2
                }
                Regex("^ {0,3}(?:(?:\\*[ \t]*){3,}|(?:-[ \t]*){3,}|(?:_[ \t]*){3,})$").matches(line) -> { out.add(MdBlock.Rule); i++ }
                headingLevel(line) != null -> {
                    val prefix = Regex("^ {0,3}#{1,6}\\s+").find(line)!!
                    val level = headingLevel(line)!!
                    out.add(MdBlock.Heading(level, line.substring(prefix.range.last + 1).trimEnd().replace(Regex("\\s+#+\\s*$"), ""))); i++
                }
                quotePrefix(line) != null -> {
                    val quote = StringBuilder(); var hasQuoteLine = false
                    while (i < lines.size && quotePrefix(lines[i]) != null) {
                        if (hasQuoteLine) quote.append('\n')
                        quote.append(lines[i++].trimStart().removePrefix("> "))
                        hasQuoteLine = true
                    }
                    gap(); out.add(MdBlock.Quote(quote.toString())); gap()
                }
                unordered.containsMatchIn(line) -> {
                    val m = unordered.find(line)!!
                    val body = line.removeRange(m.range.first, m.range.last + 1)
                    val task = Regex("^\\[([ xX])\\][ \t]+(.*)$").find(body)
                    out.add(MdBlock.Bullet(if (task == null) "•" else if (task.groupValues[1].isBlank()) "☐" else "☑", task?.groupValues?.get(2) ?: body)); i++
                }
                ordered.containsMatchIn(line) -> {
                    val m = ordered.find(line)!!; out.add(MdBlock.Bullet(m.groupValues[1], line.removeRange(m.range.first, m.range.last + 1))); i++
                }
                else -> {
                    val p = StringBuilder(line); i++
                    while (i < lines.size && lines[i].isNotBlank() && NoteAttachmentMarkdown.fence(lines[i]) == null &&
                        !Regex("^ {0,3}(?:(?:\\*[ \t]*){3,}|(?:-[ \t]*){3,}|(?:_[ \t]*){3,})$").matches(lines[i]) &&
                        !isIndentedCode(lines[i]) && headingLevel(lines[i]) == null && quotePrefix(lines[i]) == null &&
                        !unordered.containsMatchIn(lines[i]) && !ordered.containsMatchIn(lines[i]) &&
                        !(i + 1 < lines.size && tableDelimiter(lines[i + 1]) != null) &&
                        !Regex("^ {0,3}(=+|-+)[ \t]*$").matches(lines[i])) {
                        val previous = lines[i - 1]
                        val trailingSlashes = previous.takeLastWhile { it == '\\' }.length
                        val hardBreak = previous.endsWith("  ") || trailingSlashes % 2 == 1
                        if (hardBreak) {
                            if (previous.endsWith("  ")) while (p.lastOrNull() == ' ') p.setLength(p.length - 1)
                            else p.setLength(p.length - 1)
                        }
                        p.append(if (preserveLineBreaks || hardBreak) '\n' else ' ').append(lines[i].trim()); i++
                    }
                    out.add(MdBlock.Paragraph(p.toString()))
                }
            }
        }
        while (out.lastOrNull() is MdBlock.Gap) out.removeAt(out.lastIndex)
        return out
    }

    private fun tableCells(line: String): List<String> = line.trim().removePrefix("|").removeSuffix("|")
        .split(Regex("(?<!\\\\)\\|" )).map { it.trim().replace("\\|", "|") }
    private fun tableDelimiter(line: String): List<String>? {
        val cells = tableCells(line)
        if (cells.size !in 2..128 || cells.any { !Regex(":?-{3,}:?").matches(it) }) return null
        return cells.map { if (it.startsWith(':') && it.endsWith(':')) "center" else if (it.endsWith(':')) "right" else "left" }
    }

    fun isFence(line: String): Boolean = NoteAttachmentMarkdown.fence(line) != null
}
