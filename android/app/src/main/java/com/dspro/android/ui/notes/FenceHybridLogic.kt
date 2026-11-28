package com.dspro.android.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal sealed interface HybridSegment {
    data class Prose(val startOffset: Int, val endOffset: Int) : HybridSegment {
        fun sliceText(markdown: String): String =
            markdown.substring(startOffset.coerceIn(0, markdown.length), endOffset.coerceIn(startOffset, markdown.length))
    }
    data class CodeBlock(val block: ReadSegment.CodeBlock) : HybridSegment
}

internal object FenceHybridLogic {
    fun splitHybridSegments(markdown: String): List<HybridSegment> {
        val normalized = markdown.replace("\r\n", "\n").replace('\r', '\n')
        val blocks = MarkdownSyntaxCore.splitReadSegments(normalized)
            .filterIsInstance<ReadSegment.CodeBlock>()
            .sortedBy { it.startOffset }
        if (blocks.isEmpty()) return listOf(HybridSegment.Prose(0, normalized.length))
        val out = ArrayList<HybridSegment>(blocks.size * 2 + 1)
        var proseStart = 0
        for (block in blocks) {
            if (proseStart < block.startOffset) {
                out += HybridSegment.Prose(proseStart, block.startOffset - 1)
            }
            out += HybridSegment.CodeBlock(block)
            proseStart = block.endOffset + 1
        }
        if (proseStart <= normalized.length) {
            out += HybridSegment.Prose(proseStart, normalized.length)
        }
        return out
    }

    fun findActiveHybridSegment(segments: List<HybridSegment>, caret: Int): Int {
        if (segments.isEmpty() || caret < 0) return -1
        val c = caret
        var proseHit = -1
        segments.forEachIndexed { index, segment ->
            when (segment) {
                is HybridSegment.CodeBlock -> {
                    val b = segment.block
                    if (c in b.startOffset..b.endOffset) return index
                }
                is HybridSegment.Prose -> if (c in segment.startOffset..segment.endOffset) proseHit = index
            }
        }
        if (proseHit >= 0) return proseHit
        for (index in segments.indices.reversed()) {
            val segment = segments[index]
            when (segment) {
                is HybridSegment.CodeBlock -> {
                    val b = segment.block
                    if (c == b.endOffset + 1) {
                        val next = segments.getOrNull(index + 1)
                        if (next is HybridSegment.Prose) return index + 1
                        return index
                    }
                    if (c == b.startOffset - 1) {
                        val prev = segments.getOrNull(index - 1)
                        if (prev is HybridSegment.Prose) return index - 1
                    }
                }
                else -> Unit
            }
        }
        return -1
    }

    fun safeBlockInsertOffset(markdown: String, cursorOffset: Int): Int {
        val caret = cursorOffset.coerceIn(0, markdown.length)
        for (segment in MarkdownSyntaxCore.splitReadSegments(markdown)) {
            if (segment is ReadSegment.CodeBlock && caret in segment.startOffset..segment.endOffset) {
                return segment.endOffset
            }
        }
        if (!MarkdownSyntaxCore.isInsideFence(markdown, caret)) return caret
        val (lineIndex, _) = MarkdownSyntaxCore.offsetInLine(markdown, caret)
        var cursor = 0
        markdown.lineSequence().forEachIndexed { index, line ->
            if (index == lineIndex) return (cursor + line.length).coerceAtMost(markdown.length)
            cursor += line.length + 1
        }
        return markdown.length
    }

    fun applySafeInsertField(value: TextFieldValue): TextFieldValue {
        val safe = safeBlockInsertOffset(value.text, value.selection.min)
        return if (safe == value.selection.min) value else value.copy(selection = TextRange(safe, safe))
    }

    fun applyHybridSliceEdit(
        fullText: String,
        sliceStart: Int,
        sliceEnd: Int,
        local: TextFieldValue,
        expectedSlice: String,
    ): TextFieldValue {
        if (local.text == expectedSlice) {
            val start = (sliceStart + local.selection.start).coerceIn(sliceStart, sliceEnd)
            val end = (sliceStart + local.selection.end).coerceIn(sliceStart, sliceEnd)
            return TextFieldValue(fullText, TextRange(start, end))
        }
        val merged = MarkdownSyntaxCore.mergeSliceEdit(fullText, sliceStart, sliceEnd, local.text)
        val selStart = (sliceStart + local.selection.start).coerceIn(0, merged.length)
        val selEnd = (sliceStart + local.selection.end).coerceIn(0, merged.length)
        return TextFieldValue(merged, TextRange(selStart, selEnd))
    }
}