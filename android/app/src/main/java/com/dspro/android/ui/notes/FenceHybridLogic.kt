package com.dspro.android.ui.notes

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue

internal object FenceHybridLogic {
    private fun fenceSliceEnd(markdown: String, block: ReadSegment.CodeBlock): Int {
        var end = block.endOffset + 1
        if (end < markdown.length && markdown[end] == '\n') end++
        return end.coerceAtMost(markdown.length)
    }

    fun safeBlockInsertOffset(markdown: String, cursorOffset: Int): Int {
        val caret = cursorOffset.coerceIn(0, markdown.length)
        for (segment in MarkdownSyntaxCore.splitReadSegments(markdown)) {
            if (segment is ReadSegment.CodeBlock && caret in segment.startOffset until fenceSliceEnd(markdown, segment)) {
                return fenceSliceEnd(markdown, segment)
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
        return MarkdownSyntaxCore.globalSelectionFromLocal(sliceStart, local).copy(text = merged)
    }
}