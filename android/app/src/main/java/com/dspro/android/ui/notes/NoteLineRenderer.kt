package com.dspro.android.ui.notes

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp
import com.dspro.android.ui.MarkdownParser
import com.dspro.android.ui.inlineMarkdown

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

    private fun AnnotatedString.Builder.appendCodeFenceLine(line: String) {
        val start = length
        append(line)
        if (line.isEmpty()) return
        addStyle(SpanStyle(color = inlineCodeFg.copy(alpha = 0.86f), background = Color.Unspecified, fontFamily = null), start, length)
    }

    private fun AnnotatedString.Builder.appendRawFenceLine(line: String) {
        val start = length
        append(line)
        if (line.isNotEmpty()) {
            addStyle(
                SpanStyle(color = onSurfaceVariant.copy(alpha = 0.42f), fontSize = 12.sp, fontFamily = null),
                start,
                length,
            )
        }
    }

    private fun AnnotatedString.Builder.appendHiddenFenceLine(line: String) {
        if (line.isNotEmpty()) append("\u200B".repeat(line.length))
    }

    private fun AnnotatedString.Builder.appendFoldedCodeBodyLine(line: String) {
        val start = length
        append(line)
        if (line.isEmpty()) return
        addStyle(SpanStyle(color = inlineCodeFg.copy(alpha = 0.86f), background = fenceCodeBg, fontFamily = null), start, length)
    }

    fun render(source: String, activeLineStart: Int, caret: Int = -1): AnnotatedString = buildAnnotatedString {
        val editingFence = MarkdownSyntaxCore.fenceOpenLineStartContainingCaret(source, caret)
        var offset = 0
        var open: FenceOpenState? = null
        var fenceOpenStart = -1
        source.splitToSequence('\n').forEachIndexed { index, line ->
            if (index > 0) append('\n')
            val role = MarkdownSyntaxCore.fenceLineRole(line, open)
            when (role) {
                is FenceLineRole.Open -> {
                    fenceOpenStart = offset
                    if (editingFence == fenceOpenStart) appendRawFenceLine(line) else appendHiddenFenceLine(line)
                }
                FenceLineRole.Close -> {
                    if (editingFence == fenceOpenStart) appendRawFenceLine(line) else appendHiddenFenceLine(line)
                    fenceOpenStart = -1
                }
                FenceLineRole.Body -> if (editingFence == fenceOpenStart) appendCodeFenceLine(line) else appendFoldedCodeBodyLine(line)
                FenceLineRole.Plain -> if (MarkdownParser.isIndentedCode(line)) appendCodeFenceLine(line) else {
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