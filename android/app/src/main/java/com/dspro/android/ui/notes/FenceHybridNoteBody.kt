package com.dspro.android.ui.notes

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.foundation.clickable
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.material3.Text
import androidx.compose.ui.unit.dp
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.EditorMarkdownCodeCard
import com.dspro.android.ui.PaperTokens
import com.dspro.android.ui.hairlineStroke
import com.dspro.android.ui.subtleBorderColor

@Composable
internal fun FenceHybridNoteBody(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    onEdit: (TextFieldValue) -> Unit,
    renderer: NoteLineRenderer,
    style: TextStyle,
    modifier: Modifier,
    focusBody: Boolean,
    onFocusApplied: () -> Unit,
    onFocus: (Boolean) -> Unit,
    onToggleTask: ((lineStart: Int) -> Unit)?,
    overlaySettled: Boolean,
    focusRequester: FocusRequester? = null,
) {
    val markdown = value.text
    val colors = MaterialTheme.colorScheme
    val c = Dsh.colors
    val haptic = LocalHapticFeedback.current
    val keyboard = LocalSoftwareKeyboardController.current
    val segments = remember(markdown) { MarkdownSyntaxCore.splitReadSegments(markdown) }
    val caret = value.selection.min
    val activeFence = remember(markdown, caret) { MarkdownSyntaxCore.fenceOpenLineStartContainingCaret(markdown, caret) }
    val activeTextChunk = remember(markdown, caret, activeFence, segments) {
        if (activeFence != null) null
        else MarkdownSyntaxCore.activeTextChunkContainingCaret(segments, caret)
    }
    val activeSegmentKey = activeFence ?: activeTextChunk?.startOffset
    val segmentFocus = remember(activeSegmentKey) { FocusRequester() }
    val boundFocus = if (activeSegmentKey != null) segmentFocus else focusRequester

    Column(modifier) {
        segments.forEachIndexed { index, segment ->
            val prev = segments.getOrNull(index - 1)
            val gap = when {
                segment is ReadSegment.TaskItem && prev is ReadSegment.TaskItem -> 2.dp
                segment is ReadSegment.TaskItem || prev is ReadSegment.TaskItem -> 6.dp
                else -> 4.dp
            }
            if (index > 0) Spacer(Modifier.height(gap))
            when (segment) {
                is ReadSegment.TextChunk -> if (segment.text.isNotEmpty()) {
                    if (activeTextChunk?.startOffset == segment.startOffset) {
                        HybridTextChunkField(
                            segment,
                            value,
                            onEdit,
                            renderer,
                            style,
                            SolidColor(colors.primary),
                            boundFocus ?: segmentFocus,
                            onFocus,
                            overlaySettled,
                            focusBody,
                            onFocusApplied,
                            keyboard,
                        )
                    } else {
                        HybridTextChunkPreview(segment, renderer, style) { offset ->
                            onValueChange(value.copy(selection = TextRange(offset)))
                        }
                    }
                }
                is ReadSegment.TaskItem -> TaskReadRow(
                    segment,
                    style,
                    colors,
                    renderer,
                    haptic,
                    onToggleTask ?: {},
                    { offset -> onValueChange(value.copy(selection = TextRange(offset))) },
                    { _, _ -> },
                    { _, _ -> },
                )
                is ReadSegment.CodeBlock -> if (activeFence == segment.startOffset) {
                    HybridFenceEditor(
                        segment,
                        value,
                        onEdit,
                        renderer,
                        style,
                        SolidColor(c.primary),
                        boundFocus ?: segmentFocus,
                        onFocus,
                        overlaySettled,
                        focusBody,
                        onFocusApplied,
                        keyboard,
                    )
                } else {
                    EditorMarkdownCodeCard(
                        segment.language,
                        segment.code,
                        onBodyClick = {
                            val at = MarkdownSyntaxCore.codeBlockBodyEditOffset(markdown, segment)
                            onValueChange(value.copy(selection = TextRange(at, at)))
                        },
                    )
                }
                is ReadSegment.Divider -> Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                        .clickable { onValueChange(value.copy(selection = TextRange(segment.startOffset))) },
                ) {
                    HorizontalDivider(thickness = 0.5.dp, color = subtleBorderColor(colors))
                }
            }
        }
    }
}

@Composable
private fun HybridTextChunkPreview(
    segment: ReadSegment.TextChunk,
    renderer: NoteLineRenderer,
    style: TextStyle,
    onSelect: (Int) -> Unit,
) {
    var layout by remember(segment.text) { mutableStateOf<TextLayoutResult?>(null) }
    val styleKey = remember(style) { listOf(style.color, style.fontSize, style.fontFamily, style.lineHeight, style.fontWeight) }
    val read = remember(segment.text, renderer, styleKey) {
        wrapLongAsciiRuns(renderer.render(segment.text, -1), segment.text)
    }
    Text(
        read.text,
        Modifier
            .fillMaxWidth()
            .pointerInput(segment) {
                detectTapGestures {
                    val display = layout?.getOffsetForPosition(it)?.coerceAtLeast(0) ?: 0
                    onSelect(segment.startOffset + read.offsetMapping.transformedToOriginal(display))
                }
            },
        style = style,
        onTextLayout = { layout = it },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HybridTextChunkField(
    segment: ReadSegment.TextChunk,
    global: TextFieldValue,
    onEdit: (TextFieldValue) -> Unit,
    renderer: NoteLineRenderer,
    style: TextStyle,
    cursorBrush: SolidColor,
    focusRequester: FocusRequester,
    onFocus: (Boolean) -> Unit,
    overlaySettled: Boolean,
    focusBody: Boolean,
    onFocusApplied: () -> Unit,
    keyboard: SoftwareKeyboardController?,
) {
    val sliceEnd = segment.startOffset + segment.text.length
    var local by remember(segment.startOffset) {
        val range = MarkdownSyntaxCore.localSelectionRange(
            global.selection.min,
            global.selection.max,
            segment.startOffset,
            segment.text.length,
        )
        mutableStateOf(TextFieldValue(segment.text, range))
    }
    LaunchedEffect(global.text, global.selection, segment.text) {
        val range = MarkdownSyntaxCore.localSelectionRange(
            global.selection.min,
            global.selection.max,
            segment.startOffset,
            segment.text.length,
        )
        local = when {
            local.text != segment.text -> TextFieldValue(segment.text, range)
            local.selection != range -> local.copy(selection = range, composition = null)
            else -> return@LaunchedEffect
        }
    }
    LaunchedEffect(overlaySettled, focusBody, global.selection, segment.startOffset) {
        if (!overlaySettled) return@LaunchedEffect
        val range = MarkdownSyntaxCore.localSelectionRange(
            global.selection.min,
            global.selection.max,
            segment.startOffset,
            segment.text.length,
        )
        focusRequester.requestFocus()
        if (local.selection != range) local = local.copy(selection = range, composition = null)
        if (focusBody) {
            keyboard?.show()
            onFocusApplied()
        }
    }
    val bringIntoView = remember(segment.startOffset) { BringIntoViewRequester() }
    val caret = local.selection.min
    val lineStart = local.text.lastIndexOf('\n', (caret - 1).coerceAtLeast(0)) + 1
    val transformed = remember(local.text, lineStart, caret) {
        wrapLongAsciiRuns(renderer.render(local.text, lineStart, caret), local.text)
    }
    HybridSliceField(
        local,
        { next ->
            local = next
            onEdit(
                FenceHybridLogic.applyHybridSliceEdit(
                    global.text,
                    segment.startOffset,
                    sliceEnd,
                    next,
                    segment.text,
                ),
            )
        },
        style,
        cursorBrush,
        transformed,
        bringIntoView,
        overlaySettled,
        local.selection.min,
        Modifier
            .fillMaxWidth()
            .heightIn(min = 24.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { onFocus(it.isFocused) },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HybridFenceEditor(
    segment: ReadSegment.CodeBlock,
    global: TextFieldValue,
    onEdit: (TextFieldValue) -> Unit,
    renderer: NoteLineRenderer,
    style: TextStyle,
    cursorBrush: SolidColor,
    focusRequester: FocusRequester,
    onFocus: (Boolean) -> Unit,
    overlaySettled: Boolean,
    focusBody: Boolean,
    onFocusApplied: () -> Unit,
    keyboard: SoftwareKeyboardController?,
) {
    val slice = remember(global.text, segment) { MarkdownSyntaxCore.fenceMarkdownSlice(global.text, segment) }
    val sliceStart = segment.startOffset
    val sliceEnd = sliceStart + slice.length
    var local by remember(sliceStart) {
        val range = MarkdownSyntaxCore.localSelectionRange(
            global.selection.min,
            global.selection.max,
            sliceStart,
            slice.length,
        )
        mutableStateOf(TextFieldValue(slice, range))
    }
    LaunchedEffect(global.text, global.selection, slice) {
        val range = MarkdownSyntaxCore.localSelectionRange(
            global.selection.min,
            global.selection.max,
            sliceStart,
            slice.length,
        )
        local = when {
            local.text != slice -> TextFieldValue(slice, range)
            local.selection != range -> local.copy(selection = range, composition = null)
            else -> return@LaunchedEffect
        }
    }
    LaunchedEffect(overlaySettled, focusBody, global.selection, sliceStart) {
        if (!overlaySettled) return@LaunchedEffect
        val range = MarkdownSyntaxCore.localSelectionRange(
            global.selection.min,
            global.selection.max,
            sliceStart,
            slice.length,
        )
        focusRequester.requestFocus()
        if (local.selection != range) local = local.copy(selection = range, composition = null)
        if (focusBody) {
            keyboard?.show()
            onFocusApplied()
        }
    }
    val bringIntoView = remember(sliceStart) { BringIntoViewRequester() }
    var focused by remember(sliceStart) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val caret = local.selection.min
    val lineStart = local.text.lastIndexOf('\n', (caret - 1).coerceAtLeast(0)) + 1
    val transformed = remember(local.text, lineStart, caret) {
        wrapLongAsciiRuns(renderer.render(local.text, lineStart, caret), local.text)
    }
    Surface(
        shape = PaperTokens.ShapeSm,
        color = scheme.surfaceContainerLow,
        border = if (focused) BorderStroke(0.5.dp, scheme.primary.copy(alpha = 0.45f)) else hairlineStroke(subtleBorderColor(scheme)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
    ) {
        HybridSliceField(
            local,
            { next ->
                local = next
                onEdit(
                    FenceHybridLogic.applyHybridSliceEdit(
                        global.text,
                        sliceStart,
                        sliceEnd,
                        next,
                        slice,
                    ),
                )
            },
            style.copy(platformStyle = PlatformTextStyle(includeFontPadding = false)),
            cursorBrush,
            transformed,
            bringIntoView,
            overlaySettled,
            local.selection.min,
            Modifier
                .fillMaxWidth()
                .padding(12.dp)
                .focusRequester(focusRequester)
                .onFocusChanged {
                    focused = it.isFocused
                    onFocus(it.isFocused)
                },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HybridSliceField(
    local: TextFieldValue,
    onEdit: (TextFieldValue) -> Unit,
    style: TextStyle,
    cursorBrush: SolidColor,
    transformed: TransformedText,
    bringIntoView: BringIntoViewRequester,
    overlaySettled: Boolean,
    caret: Int,
    modifier: Modifier,
) {
    LaunchedEffect(caret, overlaySettled) {
        if (!overlaySettled) return@LaunchedEffect
        kotlinx.coroutines.delay(48)
        bringIntoView.bringIntoView()
    }
    BasicTextField(
        local,
        onEdit,
        textStyle = style,
        cursorBrush = cursorBrush,
        visualTransformation = VisualTransformation { transformed },
        modifier = modifier.bringIntoViewRequester(bringIntoView),
    )
}