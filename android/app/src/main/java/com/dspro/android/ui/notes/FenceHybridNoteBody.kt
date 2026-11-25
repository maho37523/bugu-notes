package com.dspro.android.ui.notes

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.PlatformTextStyle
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
    val keyboard = LocalSoftwareKeyboardController.current
    val hybridSegments = remember(markdown) { FenceHybridLogic.splitHybridSegments(markdown) }
    val caret = value.selection.min
    val activeIdx = remember(markdown, caret, hybridSegments) {
        FenceHybridLogic.findActiveHybridSegment(hybridSegments, caret)
    }
    val activeKey = remember(activeIdx, hybridSegments) {
        if (activeIdx < 0) null else when (val s = hybridSegments[activeIdx]) {
            is HybridSegment.Prose -> "prose-${s.startOffset}"
            is HybridSegment.CodeBlock -> "code-${s.block.startOffset}"
        }
    }
    val segmentFocus = remember(activeKey) { FocusRequester() }
    val boundFocus = if (activeKey != null) segmentFocus else focusRequester
    val lastSeg = hybridSegments.lastOrNull()
    val needsTailPad = lastSeg is HybridSegment.CodeBlock &&
        (markdown.length == lastSeg.block.endOffset || markdown.getOrNull(lastSeg.block.endOffset) != '\n')

    Column(modifier) {
        hybridSegments.forEachIndexed { index, segment ->
            val gap = if (index > 0) 4.dp else 0.dp
            if (index > 0) Spacer(Modifier.height(gap))
            when (segment) {
                is HybridSegment.Prose -> {
                    val slice = segment.sliceText(markdown)
                    val active = activeIdx == index
                    if (active) {
                        val mergeEnd = segment.startOffset + slice.length
                        HybridProseField(
                            segment.startOffset,
                            mergeEnd,
                            slice,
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
                    } else if (slice.isNotEmpty()) {
                        PaperMarkdownReadView(
                            slice,
                            Modifier.fillMaxWidth(),
                            onEditAt = { local -> onValueChange(value.copy(selection = TextRange(segment.startOffset + local))) },
                            onToggleTask = { lineStart -> onToggleTask?.invoke(segment.startOffset + lineStart) },
                        )
                    }
                }
                is HybridSegment.CodeBlock -> {
                    val block = segment.block
                    val active = activeIdx == index
                    if (active) {
                        HybridFenceEditor(
                            block,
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
                            block.language,
                            block.code,
                            onBodyClick = {
                                val at = MarkdownSyntaxCore.codeBlockBodyEditOffset(markdown, block)
                                onValueChange(value.copy(selection = TextRange(at, at)))
                            },
                        )
                    }
                }
            }
        }
        if (needsTailPad) {
            Spacer(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pointerInput(markdown) {
                        detectTapGestures {
                            val block = (lastSeg as HybridSegment.CodeBlock).block
                            val patched = if (markdown.length <= block.endOffset) {
                                markdown + "\n"
                            } else {
                                markdown.substring(0, block.endOffset + 1) + "\n" + markdown.substring(block.endOffset + 1)
                            }
                            val pos = (block.endOffset + 1).coerceAtMost(patched.length)
                            onValueChange(value.copy(text = patched, selection = TextRange(pos)))
                        }
                    },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HybridProseField(
    sliceStart: Int,
    sliceEnd: Int,
    slice: String,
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
            local.composition == null && local.selection != range -> local.copy(selection = range)
            else -> return@LaunchedEffect
        }
    }
    LaunchedEffect(overlaySettled, sliceStart) {
        if (!overlaySettled) return@LaunchedEffect
        focusRequester.requestFocus()
        if (focusBody) {
            keyboard?.show()
            onFocusApplied()
        }
    }
    val caret = local.selection.min
    val lineStart = if (caret <= 0) 0 else local.text.lastIndexOf('\n', (caret - 1).coerceAtMost(local.text.length - 1)) + 1
    val transformed = remember(local.text, lineStart, caret) {
        wrapLongAsciiRuns(renderer.render(local.text, lineStart, caret), local.text)
    }
    val bringIntoView = remember(sliceStart) { BringIntoViewRequester() }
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
        style,
        cursorBrush,
        transformed,
        bringIntoView,
        Modifier
            .fillMaxWidth()
            .focusRequester(focusRequester)
            .onFocusChanged { onFocus(it.isFocused) },
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HybridFenceEditor(
    block: ReadSegment.CodeBlock,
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
    val slice = remember(global.text, block) { MarkdownSyntaxCore.fenceMarkdownSlice(global.text, block) }
    val sliceStart = block.startOffset
    val sliceEnd = block.endOffset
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
            local.composition == null && local.selection != range -> local.copy(selection = range)
            else -> return@LaunchedEffect
        }
    }
    LaunchedEffect(overlaySettled, sliceStart) {
        if (!overlaySettled) return@LaunchedEffect
        focusRequester.requestFocus()
        if (focusBody) {
            keyboard?.show()
            onFocusApplied()
        }
    }
    var focused by remember(sliceStart) { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val caret = local.selection.min
    val lineStart = if (caret <= 0) 0 else local.text.lastIndexOf('\n', (caret - 1).coerceAtMost(local.text.length - 1)) + 1
    val transformed = remember(local.text, lineStart, caret) {
        wrapLongAsciiRuns(renderer.render(local.text, lineStart, caret), local.text)
    }
    val bringIntoView = remember(sliceStart) { BringIntoViewRequester() }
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
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp)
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
    modifier: Modifier,
) {
    BasicTextField(
        local,
        onEdit,
        textStyle = style,
        cursorBrush = cursorBrush,
        visualTransformation = VisualTransformation { transformed },
        modifier = modifier.bringIntoViewRequester(bringIntoView),
    )
}