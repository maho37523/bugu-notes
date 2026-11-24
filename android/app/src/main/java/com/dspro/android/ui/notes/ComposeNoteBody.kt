package com.dspro.android.ui.notes

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dspro.android.ui.*
import com.dspro.android.ui.paperAccentText
import com.dspro.android.ui.paperSecondaryText
import kotlin.math.roundToInt

@Composable
internal fun ComposeNoteBody(
    document: NoteDocument, isEditing: Boolean, focusBody: Boolean, onFocusApplied: () -> Unit,
    onEditAt: (Int?) -> Unit, onFocus: (Boolean) -> Unit, suggestion: PaperSuggestion?,
    inlineAction: PaperInlineAction?, onAcceptSuggestion: () -> Unit,
) {
    val c = Dsh.colors
    val colors = MaterialTheme.colorScheme
    val style = MaterialTheme.typography.bodyLarge.copy(color = colors.onBackground, platformStyle = PlatformTextStyle(includeFontPadding = false))
    val markdown = document.markdown
    val renderer = remember(colors, c) {
        NoteLineRenderer(c.accent, codeBlockSurface(colors), inlineCodeBg(colors), inlineCodeFg(colors),
            colors.primary, colors.onSurfaceVariant, colors.onSurfaceVariant.copy(alpha = 0.45f))
    }
    val inputModifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics { contentDescription = "笔记正文" }
    val view = LocalView.current
    fun tapRead(display: Int, mapping: androidx.compose.ui.text.input.OffsetMapping, base: Int) {
        val absolute = base + mapping.transformedToOriginal(display)
        MarkdownSyntaxCore.toggleTaskTap(markdown, absolute)?.let { updated ->
            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            document.edit(TextFieldValue(updated, TextRange(absolute.coerceAtMost(updated.length))), typing = false)
        } ?: onEditAt(absolute)
    }
    Box(Modifier.fillMaxWidth().padding(horizontal = EditorHorizontalPaddingDp.dp)) {
        if (!isEditing) {
            val segments = remember(markdown) { MarkdownSyntaxCore.splitReadSegments(markdown) }
            val root = inputModifier.semantics { onClick("编辑正文") { onEditAt(null); true } }
            if (markdown.isEmpty()) Text("写下你的想法…", root, color = colors.paperSecondaryText, style = style)
            else Column(root, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                segments.forEach { segment ->
                    when (segment) {
                        is ReadSegment.TextChunk -> {
                            var layout by remember(segment.text) { mutableStateOf<TextLayoutResult?>(null) }
                            val read = remember(segment.text, renderer) { wrapLongAsciiRuns(renderer.render(segment.text, -1), segment.text) }
                            Text(read.text, Modifier.fillMaxWidth().pointerInput(segment, markdown) {
                                detectTapGestures { tapRead(layout?.getOffsetForPosition(it)?.coerceAtLeast(0) ?: 0, read.offsetMapping, segment.startOffset) }
                            }, style = style, onTextLayout = { layout = it })
                        }
                        is ReadSegment.CodeBlock -> EditorMarkdownCodeCard(
                            segment.language.ifBlank { "纯文本" }, segment.code, onBodyClick = { onEditAt(segment.startOffset) },
                        )
                    }
                }
            }
        } else {
            val read = remember(markdown, renderer) { wrapLongAsciiRuns(renderer.render(markdown, -1), markdown) }
            var layout by remember(markdown, isEditing) { mutableStateOf<TextLayoutResult?>(null) }
            val focus = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            val field = document.value
            var focused by remember { mutableStateOf(false) }
            val lineStart = if (focused) markdown.lastIndexOf('\n', field.selection.min - 1) + 1 else -1
            val transformed = remember(markdown, renderer, lineStart, read) {
                if (lineStart == -1) read else wrapLongAsciiRuns(renderer.render(markdown, lineStart), markdown)
            }
            val transformation = remember(transformed) { VisualTransformation { transformed } }
            val measurer = rememberTextMeasurer()
            BasicTextField(field, { next ->
                val edited = if (field.text == next.text) next else automaticEdit(field, next)
                document.edit(edited, typing = edited == next)
            }, textStyle = style, cursorBrush = SolidColor(c.primary), visualTransformation = transformation,
                modifier = inputModifier.focusRequester(focus).onFocusChanged { focused = it.isFocused; onFocus(it.isFocused) }
                    .onPreviewKeyEvent {
                        if (it.key != Key.Tab || it.type != KeyEventType.KeyDown || field.composition != null) false
                        else { if (!it.isShiftPressed && suggestion != null) onAcceptSuggestion() else document.edit(indentLines(document.value, it.isShiftPressed)); true }
                    }.drawWithContent {
                        drawContent(); val ready = suggestion ?: return@drawWithContent; val textLayout = layout ?: return@drawWithContent
                        val caret = textLayout.getCursorRect(transformed.offsetMapping.originalToTransformed(field.selection.end))
                        clipRect { drawText(measurer, ready.text, Offset(caret.right + 2.dp.toPx(), caret.top),
                            style.copy(color = ready.ink.copy(alpha = 0.66f))) }
                    }, onTextLayout = { layout = it },
                decorationBox = { inner -> Box { if (markdown.isEmpty()) Text("写下你的想法…", color = colors.paperSecondaryText, style = style); inner() } })
            val textLayout = layout
            if (inlineAction != null && textLayout != null && suggestion == null) {
                val caret = textLayout.getCursorRect(transformed.offsetMapping.originalToTransformed(inlineAction.offset))
                val badgeStyle = MaterialTheme.typography.labelSmall
                if (caret.right + measurer.measure(inlineAction.label, badgeStyle).size.width + 12 < textLayout.size.width) {
                    Box(Modifier.offset { IntOffset(caret.right.roundToInt() + 6.dp.roundToPx(), caret.top.roundToInt()) }) {
                        Text(inlineAction.label, Modifier.clickable(role = Role.Button, onClick = inlineAction.click),
                            color = colors.paperAccentText, style = badgeStyle)
                    }
                }
            }
            LaunchedEffect(focusBody) { if (focusBody) { focus.requestFocus(); keyboard?.show(); onFocusApplied() } }
        }
    }
}