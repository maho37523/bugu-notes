package com.dspro.android.ui.notes

import androidx.compose.foundation.clickable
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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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
    val overlaySettled = com.dspro.android.ui.LocalOverlayTransitionSettled.current; val c = Dsh.colors
    val colors = MaterialTheme.colorScheme
    val style = canonicalPaperBodyStyle(MaterialTheme.typography.bodyLarge.copy(color = colors.onBackground))
    val markdown = document.markdown
    val renderer = remember(colors, c) {
        NoteLineRenderer(c.accent, codeBlockSurface(colors), inlineCodeBg(colors), inlineCodeFg(colors),
            colors.primary, colors.onSurfaceVariant, colors.onSurfaceVariant.copy(alpha = 0.48f))
    }
    val inputModifier = Modifier.fillMaxWidth().heightIn(min = 64.dp).semantics { contentDescription = "笔记正文" }
    Box(Modifier.fillMaxWidth().padding(horizontal = EditorHorizontalPaddingDp.dp)) {
        if (!isEditing) {
            val root = inputModifier.semantics { onClick("编辑正文") { onEditAt(null); true } }
            if (markdown.isEmpty()) {
                Text("写下你的想法…", root, color = colors.paperSecondaryText, style = style)
            } else {
                PaperMarkdownReadView(
                    markdown,
                    root,
                    onEditAt = { onEditAt(it) },
                    onToggleTask = { lineStart ->
                        MarkdownSyntaxCore.toggleTaskAtOffset(markdown, lineStart)?.let { updated ->
                            document.edit(TextFieldValue(updated, TextRange(lineStart.coerceAtMost(updated.length))), typing = false)
                        }
                    },
                )
            }
        } else if (MarkdownSyntaxCore.hasFencedCodeBlocks(markdown)) {
            val field = document.value
            FenceHybridNoteBody(
                field,
                onValueChange = { next -> document.edit(next, typing = false) },
                onEdit = { next ->
                    val current = document.value
                    val edited = if (current.text == next.text) next else automaticEdit(current, next)
                    document.edit(edited, typing = edited == next)
                },
                renderer,
                style,
                inputModifier,
                focusBody,
                onFocusApplied,
                onFocus,
                onToggleTask = { lineStart ->
                    MarkdownSyntaxCore.toggleTaskAtOffset(markdown, lineStart)?.let { updated ->
                        document.edit(TextFieldValue(updated, TextRange(lineStart.coerceAtMost(updated.length))), typing = false)
                    }
                },
                overlaySettled,
            )
        } else {
            var layout by remember(markdown, isEditing) { mutableStateOf<TextLayoutResult?>(null) }
            val focus = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            val field = document.value
            var focused by remember { mutableStateOf(false) }
            val caret = if (focused) field.selection.min else -1
            val lineStart = if (focused) markdown.lastIndexOf('\n', field.selection.min - 1) + 1 else -1
            val transformed = remember(markdown, renderer, lineStart, caret) {
                wrapLongAsciiRuns(renderer.render(markdown, lineStart, caret), markdown)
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
                        Text(inlineAction.label, Modifier.clickable(onClick = inlineAction.click),
                            color = colors.paperAccentText, style = badgeStyle)
                    }
                }
            }
            LaunchedEffect(overlaySettled, focusBody) {
                if (overlaySettled && focusBody) {
                    focus.requestFocus()
                    keyboard?.show()
                    onFocusApplied()
                }
            }
        }
    }
}