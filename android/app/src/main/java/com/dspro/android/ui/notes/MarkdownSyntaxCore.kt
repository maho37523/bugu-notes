package com.dspro.android.ui.notes

import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import com.dspro.android.data.notes.AttachmentEntity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import com.dspro.android.ui.MarkdownParser
import com.dspro.android.ui.inlineMarkdown
internal data class MarkdownRenderStyle(
    val bodyTypeface: Typeface, val titleTypeface: Typeface, val textColor: Int, val isDark: Boolean, val width: Int,
    val accent: Color, val codeBackground: Color, val fenceBackground: Color, val fenceFadeArgb: Int,
    val attachments: List<AttachmentEntity>, val imageDimensions: Map<String, Pair<Int, Int>>, val failureHints: Map<String, String>,
)

internal data class MarkdownRenderSnapshot(val text: String, val style: MarkdownRenderStyle)

internal data class TaskLineMatch(val indent: String, val checked: Boolean, val prefixLength: Int)

internal sealed interface ReadSegment {
    data class TextChunk(val text: String, val startOffset: Int) : ReadSegment
    data class TaskItem(
        val indentLevel: Int,
        val checked: Boolean,
        val content: String,
        val lineStartOffset: Int,
        val lineEndOffset: Int,
        val contentStartOffset: Int,
    ) : ReadSegment
    data class CodeBlock(
        val language: String,
        val code: String,
        val startOffset: Int,
        val endOffset: Int,
    ) : ReadSegment
    data class Divider(val startOffset: Int) : ReadSegment
}

internal data class FenceOpenState(val fenceChar: Char, val fenceLen: Int, val infoString: String)

internal fun canonicalPaperBodyStyle(base: TextStyle): TextStyle {
    val resolvedLineHeight = base.lineHeight.takeIf { it.isSpecified } ?: (base.fontSize * 1.55f)
    return base.copy(
        lineHeight = resolvedLineHeight,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
        lineHeightStyle = LineHeightStyle(
            alignment = LineHeightStyle.Alignment.Center,
            trim = LineHeightStyle.Trim.None,
        ),
    )
}

internal fun computeTaskCheckboxTopOffsetDp(lineHeightDp: Float, boxSizeDp: Float): Float =
    ((lineHeightDp - boxSizeDp) / 2f).coerceAtLeast(0f)

internal object MarkdownSyntaxCore {
  private val openFence = Regex("""^\s{0,3}(`{3,}|~{3,})(.*)$""")
    private val taskLine =
        Regex("""^(\s*)[-*+]\s+\[([ xX])\](\s+|$)""")
    private val taskTitlePrefix = Regex("""^[-*+]\s+\[[ xX]\]\s*""", RegexOption.IGNORE_CASE)
    private val unorderedTitlePrefix = Regex("""^[-*+]\s+""")
    private val orderedTitlePrefix = Regex("""^\d+[.)]\s+""")
    private val quoteTitlePrefix = Regex("""^>\s*""")
    private val headingTitlePrefix = Regex("""^#{1,6}\s+""")
    private val attachmentOnlyLine = Regex("""^\s*!?\[[^\]]*]\(attachment:[^)]+\)\s*$""")
    private val wikiTitle = Regex("""\[\[(?:note:[^|\]]+\|)?([^\]]+)]]""")
    private val mdLinkTitle = Regex("""\[([^]]+)]\([^)]+\)""")
    fun isHorizontalDividerLine(line: String): Boolean {
        val leading = line.takeWhile { it == ' ' || it == '\t' }.length
        if (leading > 3) return false
        val trimmed = line.drop(leading)
        if (trimmed.length < 3) return false
        val marker = trimmed.first()
        if (marker !in "-*_") return false
        var i = 0
        var count = 0
        while (i < trimmed.length) {
            when (trimmed[i]) {
                marker -> { count++; i++ }
                ' ', '\t' -> i++
                else -> return false
            }
        }
        return count >= 3
    }

    fun parseFenceOpen(line: String): FenceOpenState? {
        val match = openFence.find(line) ?: return null
        val marker = match.groupValues[1]
        val fenceChar = marker.first()
        val fenceLen = marker.length
        val infoString = match.groupValues[2].trim()
        return FenceOpenState(fenceChar, fenceLen, infoString)
    }

    fun isFenceClose(line: String, open: FenceOpenState): Boolean {
        val leading = line.takeWhile { it == ' ' || it == '\t' }.length
        if (leading > 3) return false
        val trimmed = line.trimStart()
        if (trimmed.isEmpty() || trimmed.first() != open.fenceChar) return false
        val count = trimmed.takeWhile { it == open.fenceChar }.length
        return count >= open.fenceLen && trimmed.drop(count).isBlank()
    }

    fun containsMarkdownTable(markdown: String): Boolean {
        if (!markdown.contains('|')) return false
        val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').lines()
        val delimCell = Regex(":?-{3,}:?")
        fun cells(line: String) = line.trim().removePrefix("|").removeSuffix("|").split(Regex("(?<!\\\\)\\|")).map { it.trim().replace("\\|", "|") }
        var i = 0; var open: FenceOpenState? = null
        while (i < lines.size) {
            val line = lines[i]
            when {
                open != null -> { if (isFenceClose(line, open!!)) open = null; i++ }
                parseFenceOpen(line) != null -> { open = parseFenceOpen(line); i++ }
                else -> {
                    if (i + 1 < lines.size) { val h = cells(line); val d = cells(lines[i + 1]); if (h.size > 1 && d.size == h.size && d.all { delimCell.matches(it) }) return true }
                    i++
                }
            }
        }
        return false
    }
    fun splitReadSegments(markdown: String): List<ReadSegment> {
        if (markdown.isEmpty()) return listOf(ReadSegment.TextChunk("", 0))
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        val out = ArrayList<ReadSegment>()
        var offset = 0
        var chunk = StringBuilder()
        var chunkStart = 0
        var open: FenceOpenState? = null
        var codeStart = 0
        val code = StringBuilder()

        fun flushChunk() {
            if (chunk.isEmpty()) return
            out.add(ReadSegment.TextChunk(chunk.toString(), chunkStart))
            chunk = StringBuilder()
        }

        lines.forEachIndexed { index, line ->
            val lineStart = offset
            val opening = parseFenceOpen(line)
            when {
                open == null && opening != null -> {
                    flushChunk()
                    open = opening
                    codeStart = lineStart
                    code.clear()
                }
                open != null && isFenceClose(line, open!!) -> {
                    val language = open!!.infoString.takeWhile { !it.isWhitespace() }.take(40)
                    val closeEnd = lineStart + line.length
                    out.add(
                        ReadSegment.CodeBlock(
                            language = language,
                            code = code.toString(),
                            startOffset = codeStart,
                            endOffset = closeEnd,
                        ),
                    )
                    open = null
                    chunkStart = closeEnd + if (index < lines.lastIndex) 1 else 0
                    chunk = StringBuilder()
                }
                open != null -> {
                    if (code.isNotEmpty()) code.append('\n')
                    code.append(line)
                }
                else -> when {
                    matchTaskLine(line) != null -> {
                        flushChunk()
                        val task = matchTaskLine(line)!!
                        val indentLevel = task.indent.replace("\t", "    ").length / 2
                        val contentStart = lineStart + task.prefixLength
                        val content = line.substring(task.prefixLength.coerceAtMost(line.length))
                        out.add(
                            ReadSegment.TaskItem(
                                indentLevel = indentLevel,
                                checked = task.checked,
                                content = content,
                                lineStartOffset = lineStart,
                                lineEndOffset = lineStart + line.length,
                                contentStartOffset = contentStart,
                            ),
                        )
                    }
                    isHorizontalDividerLine(line) -> {
                        flushChunk()
                        out.add(ReadSegment.Divider(lineStart))
                    }
                    else -> {
                        if (chunk.isNotEmpty()) chunk.append('\n')
                        chunk.append(line)
                        if (chunk.length == line.length) chunkStart = lineStart
                    }
                }
            }
            offset = lineStart + line.length + 1
        }
        if (open != null) {
            chunk.clear()
            chunkStart = codeStart
            chunk.append(normalized.substring(codeStart.coerceAtMost(normalized.length)))
            flushChunk()
        } else {
            flushChunk()
        }
        if (out.isEmpty()) out += ReadSegment.TextChunk("", 0)
        return out
    }

    /** Start offset of each line in [text] (after normalizing line endings). */
    fun extractParagraphAnchorLineOffsets(text: String): List<Int> {
        if (text.isEmpty()) return listOf(0)
        val normalized = text.replace("\r\n", "\n").replace('\r', '\n')
        val offsets = mutableListOf(0)
        var cursor = 0
        normalized.lineSequence().forEach { line ->
            cursor += line.length + 1
            offsets += cursor.coerceAtMost(normalized.length)
        }
        return offsets
    }

    fun matchTaskLine(line: String): TaskLineMatch? {
        val match = taskLine.find(line) ?: return null
        val indent = match.groupValues[1]
        val checked = match.groupValues[2].isNotBlank()
        return TaskLineMatch(indent, checked, match.range.last + 1)
    }

    fun automaticTitleFromBody(body: String): String {
        for (raw in body.lineSequence()) {
            val line = raw.trim()
            if (line.isEmpty()) continue
            if (parseFenceOpen(line) != null || isHorizontalDividerLine(line) || attachmentOnlyLine.matches(line)) continue
            var peeled = line
            while (true) {
                val next = when {
                    headingTitlePrefix.containsMatchIn(peeled) -> headingTitlePrefix.replaceFirst(peeled, "")
                    taskTitlePrefix.containsMatchIn(peeled) -> taskTitlePrefix.replaceFirst(peeled, "")
                    orderedTitlePrefix.containsMatchIn(peeled) -> orderedTitlePrefix.replaceFirst(peeled, "")
                    unorderedTitlePrefix.containsMatchIn(peeled) -> unorderedTitlePrefix.replaceFirst(peeled, "")
                    quoteTitlePrefix.containsMatchIn(peeled) -> quoteTitlePrefix.replaceFirst(peeled, "")
                    else -> break
                }
                peeled = next.trim()
            }
            peeled = stripInlineTitleMarks(peeled)
            if (peeled.isNotBlank()) return peeled.take(40)
        }
        return ""
    }

    private fun stripInlineTitleMarks(text: String): String {
        var out = text
        out = wikiTitle.replace(out) { it.groupValues[1] }
        out = mdLinkTitle.replace(out) { it.groupValues[1] }
        out = stripPaired(out, "**").let { stripPaired(it, "__") }.let { stripPaired(it, "~~") }
        out = out.replace(Regex("""`([^`]+)`"""), "$1")
        return out.trim()
    }

    private fun stripPaired(text: String, marker: String): String {
        var out = text
        while (true) {
            val start = out.indexOf(marker)
            if (start < 0) break
            val end = out.indexOf(marker, start + marker.length)
            if (end < 0) break
            out = out.removeRange(end, end + marker.length)
                .removeRange(start, start + marker.length)
        }
        return out
    }

    fun toggleTaskAtLine(markdown: String, lineIndex: Int): String? {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val lines = normalized.split('\n')
        if (lineIndex !in lines.indices) return null
        return toggleTaskOnLine(lines, lineIndex)?.joinToString("\n")
    }

    fun toggleTaskAtOffset(markdown: String, charOffset: Int): String? {
        if (charOffset < 0 || charOffset > markdown.length) return null
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        var lineIndex = 0
        var cursor = 0
        for (line in normalized.split('\n')) {
            val lineEnd = cursor + line.length
            if (charOffset <= lineEnd) return toggleTaskAtLine(normalized, lineIndex)
            cursor = lineEnd + 1
            lineIndex++
        }
        return null
    }

    private fun toggleTaskOnLine(lines: List<String>, lineIndex: Int): List<String>? {
        val line = lines[lineIndex]
        val match = taskLine.find(line) ?: return null
        val bracket = line.indexOf('[', match.range.first)
        if (bracket < 0) return null
        val replacement = if (match.groupValues[2].isBlank()) "[x]" else "[ ]"
        val newLine = line.replaceRange(bracket, bracket + 3, replacement)
        return lines.toMutableList().also { it[lineIndex] = newLine }
    }

    fun isCheckboxTapOffset(lineText: String, localColumn: Int): Boolean {
        val task = matchTaskLine(lineText) ?: return false
        if (localColumn < 0) return false
        val marker = lineText.indexOfFirst { it !in " \t" }
        val bracket = lineText.indexOf('[', marker)
        if (bracket < 0) return false
        val hotEnd = (bracket + 4).coerceAtMost(lineText.length)
        return localColumn in marker..<hotEnd
    }

    fun offsetInLine(markdown: String, charOffset: Int): Pair<Int, Int> {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        var cursor = 0
        var lineIndex = 0
        for (line in normalized.split('\n')) {
            val lineEnd = cursor + line.length
            if (charOffset <= lineEnd) return lineIndex to (charOffset - cursor)
            cursor = lineEnd + 1
            lineIndex++
        }
        val last = normalized.split('\n').lastOrNull() ?: ""
        return (normalized.split('\n').size - 1).coerceAtLeast(0) to last.length
    }

    fun lineTextAtOffset(markdown: String, charOffset: Int): String? {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        var cursor = 0
        for (line in normalized.split('\n')) {
            val lineEnd = cursor + line.length
            if (charOffset <= lineEnd) return line
            cursor = lineEnd + 1
        }
        return normalized.split('\n').lastOrNull()
    }

    fun isInsideFence(text: String, cursor: Int): Boolean {
        var open: FenceOpenState? = null
        text.take(cursor.coerceAtMost(text.length)).lineSequence().forEach { line ->
            val opening = parseFenceOpen(line)
            when {
                open == null && opening != null -> open = opening
                open != null && isFenceClose(line, open!!) -> open = null
            }
        }
        return open != null
    }

    /** Editor fence line roles for styling without leaking code styles past the closing fence. */
    fun fenceLineRole(line: String, open: FenceOpenState?): FenceLineRole {
        val opening = parseFenceOpen(line)
        return when {
            open == null && opening != null -> FenceLineRole.Open(opening)
            open != null && isFenceClose(line, open) -> FenceLineRole.Close
            open != null -> FenceLineRole.Body
            opening != null -> FenceLineRole.Plain
            else -> FenceLineRole.Plain
        }
    }

    fun toggleTaskTap(markdown: String, absolute: Int): String? {
        val line = lineTextAtOffset(markdown, absolute) ?: return null
        val column = offsetInLine(markdown, absolute).second
        return if (isCheckboxTapOffset(line, column)) toggleTaskAtOffset(markdown, absolute) else null
    }

    fun advanceFenceState(open: FenceOpenState?, line: String): FenceOpenState? {
        val role = fenceLineRole(line, open)
        return when (role) {
            is FenceLineRole.Open -> role.state
            FenceLineRole.Close -> null
            FenceLineRole.Body, FenceLineRole.Plain -> open
        }
    }
}

internal sealed interface FenceLineRole {
    data class Open(val state: FenceOpenState) : FenceLineRole
    data object Close : FenceLineRole
    data object Body : FenceLineRole
    data object Plain : FenceLineRole
}

internal class NoteLineRenderer(
    private val accent: Color,
    private val fenceCodeBg: Color,
    private val inlineCodeBg: Color,
    private val inlineCodeFg: Color,
    private val primary: Color,
    private val onSurfaceVariant: Color,
    private val fenceFade: Color,
) {
    private val lines = HashMap<Pair<String, Boolean>, AnnotatedString>(256)

    fun render(source: String, activeLineStart: Int): AnnotatedString = buildAnnotatedString {
        var offset = 0
        var open: FenceOpenState? = null
        source.splitToSequence('\n').forEachIndexed { index, line ->
            if (index > 0) append('\n')
            val role = MarkdownSyntaxCore.fenceLineRole(line, open)
            when (role) {
                is FenceLineRole.Open, FenceLineRole.Close -> {
                    val start = length
                    append(line)
                    if (line.isNotEmpty()) addStyle(SpanStyle(fontFamily = FontFamily.Monospace, color = fenceFade), start, length)
                }
                FenceLineRole.Body -> {
                    val start = length
                    append(line)
                    if (line.isNotEmpty()) addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = fenceCodeBg), start, length)
                }
                FenceLineRole.Plain -> if (MarkdownParser.isIndentedCode(line)) {
                    val start = length
                    append(line)
                    if (line.isNotEmpty()) addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = fenceCodeBg), start, length)
                } else {
                    val key = line to (offset == activeLineStart)
                    append(lines.getOrPut(key) { styledLine(line, key.second) })
                }
            }
            open = MarkdownSyntaxCore.advanceFenceState(open, line)
            offset += line.length + 1
        }
    }

    private fun styledLine(line: String, active: Boolean): AnnotatedString = buildAnnotatedString {
        val task = MarkdownSyntaxCore.matchTaskLine(line)
        val heading = MarkdownParser.headingLevel(line)
        val indent = line.takeWhile { it == ' ' || it == '\t' }.length
        val orderedEnd = MarkdownParser.orderedPrefix(line)
        val unordered = task == null && MarkdownParser.unorderedPrefix(line) != null
        val listPrefix = when {
            task != null -> task.prefixLength
            unordered -> indent + 2
            orderedEnd != null -> orderedEnd
            else -> 0
        }
        val prefix = when {
            heading != null -> line.indexOfFirst { it == '#' } + heading + 1
            MarkdownParser.quotePrefix(line) != null -> MarkdownParser.quotePrefix(line)!!
            listPrefix > 0 -> listPrefix
            else -> 0
        }
        val bodyStart = prefix
        when {
            task != null -> {
                if (active) append(line.take(prefix)) else {
                    append(line.take(indent))
                    append(if (task.checked) "☑" else "☐")
                    append(' ')
                    append("\u200B".repeat(prefix - indent - 2))
                }
                val bodyAt = length
                append(inlineMarkdown(line.drop(bodyStart), accent, inlineCodeBg, inlineCodeFg, showSyntax = true, hideMarkers = !active))
                if (task.checked) addStyle(SpanStyle(color = onSurfaceVariant, textDecoration = TextDecoration.LineThrough), bodyAt, length)
            }
            unordered -> {
                append(line.take(indent))
                append('•')
                append(line.substring(indent + 1, prefix))
                append(inlineMarkdown(line.drop(prefix), accent, inlineCodeBg, inlineCodeFg, showSyntax = true, hideMarkers = !active))
            }
            orderedEnd != null -> {
                append(line.take(prefix))
                append(inlineMarkdown(line.drop(prefix), accent, inlineCodeBg, inlineCodeFg, showSyntax = true, hideMarkers = !active))
            }
            else -> {
                if (heading != null || MarkdownParser.quotePrefix(line) != null) {
                    append(if (active) line.take(prefix) else "\u200B".repeat(prefix))
                } else append(line.take(prefix))
                append(inlineMarkdown(line.drop(prefix), accent, inlineCodeBg, inlineCodeFg, showSyntax = true, hideMarkers = !active))
            }
        }
        if (heading != null) {
            val size = when (heading) { 1 -> 22.sp; 2 -> 19.sp; else -> 17.sp }
            addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = size), prefix, length)
        }
        if (MarkdownParser.quotePrefix(line) != null && length > prefix) addStyle(SpanStyle(color = accent), prefix, length)
        if (task != null && task.checked && length > indent) addStyle(SpanStyle(color = primary), indent, (indent + 1).coerceAtMost(length))
    }
}

internal fun formatInline(value: TextFieldValue, prefix: String, suffix: String): TextFieldValue {
    val source = value.text
    var start = value.selection.min
    var end = value.selection.max
    val emphasis = prefix == "*" || prefix == "**"
    if (emphasis) {
        while (start < end && source[start].isWhitespace()) start++
        while (end > start && source[end - 1].isWhitespace()) end--
    }

    val selected = source.substring(start, end)
    if (emphasis && ('\n' in selected || selected.hasEmphasis(prefix.length))) {
        val formatted = selected.split('\n').joinToString("\n") { line ->
            val core = line.trim()
            val styled = when {
                core.isEmpty() -> core
                core.hasEmphasis(prefix.length) -> core.drop(prefix.length).dropLast(suffix.length)
                else -> "$prefix$core$suffix"
            }
            if (core.isEmpty()) line else line.replaceFirst(core, styled)
        }
        return TextFieldValue(source.replaceRange(start, end, formatted), TextRange(start, start + formatted.length))
    }

    val before = start - prefix.length
    val wrapped = before >= 0 && source.startsWith(prefix, before) && source.startsWith(suffix, end)
    val hasOuterEmphasis = !emphasis || start == end ||
        matchingEmphasis(
            source.take(start).takeLastWhile { it == '*' }.length,
            source.drop(end).takeWhile { it == '*' }.length,
            prefix.length,
        )
    if (wrapped && hasOuterEmphasis) {
        return TextFieldValue(source.replaceRange(before, end + suffix.length, selected), TextRange(before, before + selected.length))
    }
    return TextFieldValue(
        source.replaceRange(start, end, prefix + selected + suffix),
        TextRange(start + prefix.length, end + prefix.length),
    )
}

private fun String.hasEmphasis(length: Int): Boolean {
    val left = takeWhile { it == '*' }.length
    val right = takeLastWhile { it == '*' }.length
    return this.length > left + right && matchingEmphasis(left, right, length)
}

private fun matchingEmphasis(left: Int, right: Int, length: Int): Boolean =
    left == right && left in 1..3 && (left and length) != 0

internal fun formatLine(value: TextFieldValue, prefix: String, existingLength: Int? = null): TextFieldValue {
    val start = value.selection.min
    val lineStart = value.text.lastIndexOf('\n', start - 1) + 1
    val removing = existingLength == null && value.text.startsWith(prefix, lineStart)
    val replaced = existingLength ?: if (removing) prefix.length else 0
    val inserted = if (removing) "" else prefix
    val newText = value.text.replaceRange(lineStart, lineStart + replaced, inserted)
    val shift = inserted.length - replaced
    val selection = value.selection
    return TextFieldValue(newText, TextRange(
        (selection.start + shift).coerceAtLeast(lineStart),
        (selection.end + shift).coerceAtLeast(lineStart),
    ))
}

private val pairMap get() = typingPairs

private fun pairedDelete(old: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (old.composition != null || next.composition != null || !old.selection.collapsed) return next
    val cursor = old.selection.start
    if (cursor <= 0 || next.text.length != old.text.length - 1 ||
        !next.selection.collapsed || next.selection.start != cursor - 1
    ) return next

    if (next.text != old.text.removeRange(cursor - 1, cursor)) return next
    val right = old.text.getOrNull(cursor) ?: return next
    if (pairMap[old.text[cursor - 1]] == right) {
        return TextFieldValue(old.text.removeRange(cursor - 1, cursor + 1), TextRange(cursor - 1))
    }
    if (cursor >= 2 && old.text.substring(cursor - 2, cursor) == "[]" && right == '(') {
        val close = old.text.indexOf(')', cursor + 1)
        if (close > cursor) {
            return TextFieldValue(old.text.removeRange(cursor - 2, close + 1), TextRange(cursor - 2))
        }
    }
    return next
}

/** Only a single committed keystroke is transformed. Multi-character paste and IME composition pass through. */
internal fun automaticEdit(old: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (old.composition != null || next.composition != null) return next
    val start = old.selection.min
    val end = old.selection.max
    val inserted = next.text.length - (old.text.length - (end - start))
    val singleInsertion = inserted == 1 && next.selection.collapsed && next.selection.start == start + 1 &&
        next.text.take(start) == old.text.take(start) && next.text.drop(start + 1) == old.text.drop(end)
    if (!singleInsertion) return pairedDelete(old, next)
    val char = next.text[start]
    val lineStart = old.text.lastIndexOf('\n', start - 1) + 1
    val line = old.text.substring(lineStart, start)
    val inCode = MarkdownSyntaxCore.isInsideFence(old.text, start) || (line.startsWith("    ") && listMarker.find(line) == null)
    if (char == '\n' && old.selection.collapsed && !inCode) {
        val marker = listMarker.find(line) ?: return next
        val body = line.substring(marker.range.last + 1)
        if (body.isBlank()) {
            val indent = marker.groupValues[1]
            return TextFieldValue(old.text.replaceRange(lineStart, start, "\n" + indent), TextRange(lineStart + 1 + indent.length))
        }
        val number = marker.groupValues[3]
        val token = if (number.isEmpty()) marker.groupValues[2] else ((number.toLongOrNull() ?: return next) + 1).toString() + marker.groupValues[4]
        val task = if (marker.groupValues[5].isNotEmpty()) "[ ] " else ""
        val prefix = marker.groupValues[1] + token + " " + task
        return TextFieldValue(next.text.substring(0, start + 1) + prefix + next.text.substring(start + 1), TextRange(start + 1 + prefix.length))
    }
    if (inCode && char !in "([{'\"") return next
    val pairs = if (inCode) codePairs else typingPairs
    if (!inCode && old.selection.collapsed && char in "*_~" && old.text.getOrNull(start - 1) == char && old.text.getOrNull(start) == char && old.text.getOrNull(start - 2) != char) {
        return TextFieldValue(old.text.substring(0, start) + "$char$char" + old.text.substring(start), TextRange(start + 1))
    }
    if (char == '`' && line.trim() == "``") return next
    // Skip an existing closer. Do not apply to selections or word-internal apostrophes.
    if (old.selection.collapsed && char in pairs.values && old.text.getOrNull(start) == char &&
        !(char == '\'' && old.text.getOrNull(start - 1)?.isLetterOrDigit() == true)) {
        return old.copy(selection = TextRange(start + 1), composition = null)
    }
    val close = pairs[char] ?: return next
    if (!old.selection.collapsed) {
        val selected = old.text.substring(start, end)
        return TextFieldValue(old.text.replaceRange(start, end, "$char$selected$close"), TextRange(start + 1, end + 1))
    }
    val previous = old.text.getOrNull(start - 1)
    val following = old.text.getOrNull(start)
    if (char in "'\"*_`" && previous?.isLetterOrDigit() == true) return next
    if (following != null && !following.isWhitespace() && following !in ")]}>，。！？,.;:!?\"'”’") return next
    return TextFieldValue(next.text.substring(0, start + 1) + close + next.text.substring(start + 1), TextRange(start + 1))
}

private val codePairs = mapOf('(' to ')', '[' to ']', '{' to '}', '\'' to '\'', '"' to '"')
private val typingPairs = codePairs + mapOf('“' to '”', '‘' to '’', '`' to '`', '*' to '*', '_' to '_', '~' to '~')
private val listMarker = Regex("^([ \\t]*)(?:([-+*])|([0-9]{1,9})([.)]))[ \\t]+(\\[[ xX]\\][ \\t]+)?")

internal fun indentLines(value: TextFieldValue, outdent: Boolean): TextFieldValue {
    if (value.composition != null) return value
    val first = value.text.lastIndexOf('\n', value.selection.min - 1) + 1
    val last = if (!value.selection.collapsed && value.selection.max > first && value.text.getOrNull(value.selection.max - 1) == '\n') value.selection.max - 1 else value.selection.max
    val end = value.text.indexOf('\n', last).let { if (it < 0) value.text.length else it }
    val changes = mutableListOf<Pair<Int, Int>>()
    var offset = first
    val replacement = value.text.substring(first, end).split('\n').joinToString("\n") { line ->
        val remove = if (line.startsWith('\t')) 1 else line.takeWhile { it == ' ' }.length.coerceAtMost(2)
        val delta = if (outdent) -remove else 2
        changes.add(offset to delta)
        offset += line.length + 1
        if (outdent) line.drop(remove) else "  $line"
    }
    fun mapped(position: Int): Int = position + changes.sumOf { (at, delta) ->
        if (position < at) 0 else if (delta > 0) delta else -minOf(-delta, position - at)
    }
    return TextFieldValue(value.text.replaceRange(first, end, replacement), TextRange(mapped(value.selection.start), mapped(value.selection.end)))
}

/** Soft break opportunities exist only in the displayed value, with reversible UTF-16 offsets. */
internal fun wrapLongAsciiRuns(rendered: AnnotatedString, original: String): TransformedText {
    val breaks = BooleanArray(original.length)
    Regex("[A-Za-z0-9]{16,}").findAll(original).forEach { match ->
        for (index in match.range.first until match.range.last) breaks[index] = true
    }
    if (breaks.none { it }) return TransformedText(rendered, OffsetMapping.Identity)
    val forward = IntArray(original.length + 1)
    val backward = ArrayList<Int>(original.length * 2 + 1).apply { add(0) }
    val text = StringBuilder(original.length * 2)
    original.indices.forEach { index ->
        text.append(rendered.text[index])
        backward.add(index + 1)
        if (breaks[index]) { text.append('\u200B'); backward.add(index + 1) }
        forward[index + 1] = text.length
    }
    // Remap each style/annotation once rather than slicing every character through all spans.
    val display = buildAnnotatedString {
        append(text.toString())
        rendered.spanStyles.forEach { addStyle(it.item, forward[it.start], forward[it.end]) }
        rendered.paragraphStyles.forEach { addStyle(it.item, forward[it.start], forward[it.end]) }
        rendered.getStringAnnotations(0, rendered.length).forEach { addStringAnnotation(it.tag, it.item, forward[it.start], forward[it.end]) }
        rendered.getLinkAnnotations(0, rendered.length).forEach { range ->
            when (val link = range.item) {
                is androidx.compose.ui.text.LinkAnnotation.Url -> addLink(link, forward[range.start], forward[range.end])
                is androidx.compose.ui.text.LinkAnnotation.Clickable -> addLink(link, forward[range.start], forward[range.end])
            }
        }
    }
    return TransformedText(display, object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int = forward[offset.coerceIn(forward.indices)]
        override fun transformedToOriginal(offset: Int): Int = backward[offset.coerceIn(backward.indices)]
    })
}

