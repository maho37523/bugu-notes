package com.dspro.android.ui.notes

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.EditorMarkdownCodeCard
import com.dspro.android.ui.codeBlockSurface
import com.dspro.android.ui.inlineCodeBg
import com.dspro.android.ui.inlineCodeFg
import com.dspro.android.ui.subtleBorderColor

internal class BlockReadLineMetrics(
    val heightPx: Float,
    private val spanBottomPx: List<Pair<Int, Float>>,
    private val spanTopPx: List<Pair<Int, Float>>,
) {
    fun lineBottomForOffset(charOffset: Int): Float {
        val hit = spanBottomPx.lastOrNull { it.first <= charOffset }
        return hit?.second ?: heightPx
    }

    fun lineTopForOffset(charOffset: Int): Float {
        val hit = spanTopPx.lastOrNull { it.first <= charOffset }
        return hit?.second ?: 0f
    }
}

@Composable
internal fun PaperMarkdownReadView(
    markdown: String,
    modifier: Modifier = Modifier,
    onEditAt: (Int) -> Unit,
    onToggleTask: (lineStartOffset: Int) -> Unit,
    onLineMetrics: ((BlockReadLineMetrics) -> Unit)? = null,
    onParagraphAnchorOffsets: ((List<Pair<Int, Float>>) -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val c = Dsh.colors
    val style = MaterialTheme.typography.bodyLarge.copy(
        color = colors.onBackground,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )
    val renderer = remember(colors, c) {
        NoteLineRenderer(
            c.accent,
            codeBlockSurface(colors),
            inlineCodeBg(colors),
            inlineCodeFg(colors),
            colors.primary,
            colors.onSurfaceVariant,
            colors.onSurfaceVariant.copy(alpha = 0.45f),
        )
    }
    val segments = remember(markdown) { MarkdownSyntaxCore.splitReadSegments(markdown) }
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    var totalHeightPx by remember(markdown) { mutableFloatStateOf(0f) }
    val spanBottoms = remember(markdown) { mutableListOf<Pair<Int, Float>>() }
    val spanTops = remember(markdown) { mutableListOf<Pair<Int, Float>>() }
    val anchorSamples = remember(markdown) { mutableListOf<Pair<Int, Float>>() }

    fun recordSpanTop(startOffset: Int, topPx: Float) {
        spanTops.removeAll { it.first == startOffset }
        spanTops += startOffset to topPx
        spanTops.sortBy { it.first }
        anchorSamples.removeAll { it.first == startOffset }
        anchorSamples += startOffset to topPx
        anchorSamples.sortBy { it.first }
    }

    fun recordSpanBottom(startOffset: Int, bottomPx: Float) {
        spanBottoms.removeAll { it.first == startOffset }
        spanBottoms += startOffset to bottomPx
        spanBottoms.sortBy { it.first }
        anchorSamples.removeAll { it.first == startOffset }
        anchorSamples += startOffset to bottomPx
        anchorSamples.sortBy { it.first }
    }

    LaunchedEffect(totalHeightPx, spanBottoms.toList(), spanTops.toList()) {
        if (onLineMetrics != null) {
            onLineMetrics(BlockReadLineMetrics(totalHeightPx, spanBottoms.toList(), spanTops.toList()))
        }
    }
    LaunchedEffect(anchorSamples.toList()) {
        onParagraphAnchorOffsets?.invoke(anchorSamples.toList())
    }

    Column(modifier.onGloballyPositioned { totalHeightPx = it.size.height.toFloat() }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        segments.forEach { segment ->
            when (segment) {
                is ReadSegment.TextChunk -> if (segment.text.isEmpty()) Unit else {
                    var layout by remember(segment.text) { mutableStateOf<TextLayoutResult?>(null) }
                    val read = remember(segment.text, renderer) {
                        wrapLongAsciiRuns(renderer.render(segment.text, -1), segment.text)
                    }
                    Text(
                        read.text,
                        Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                val top = coords.positionInParent().y
                                recordSpanTop(segment.startOffset, top)
                                val bottom = top + coords.size.height
                                val lastLine = layout?.lineCount?.minus(1)?.coerceAtLeast(0) ?: 0
                                val lineBottom = layout?.let { top + it.getLineBottom(lastLine) } ?: bottom
                                recordSpanBottom(segment.startOffset + segment.text.length, lineBottom)
                            }
                            .pointerInput(segment, markdown) {
                                detectTapGestures {
                                    val display = layout?.getOffsetForPosition(it)?.coerceAtLeast(0) ?: 0
                                    val absolute = segment.startOffset + read.offsetMapping.transformedToOriginal(display)
                                    onEditAt(absolute)
                                }
                            },
                        style = style,
                        onTextLayout = { layout = it },
                    )
                }
                is ReadSegment.TaskItem -> TaskReadRow(
                    segment,
                    style,
                    colors,
                    renderer,
                    haptic,
                    onToggleTask,
                    onEditAt,
                    ::recordSpanTop,
                    ::recordSpanBottom,
                )
                is ReadSegment.CodeBlock -> {
                    val bottomPad = with(density) { 4.dp.toPx() }
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .onGloballyPositioned { coords ->
                                val top = coords.positionInParent().y
                                recordSpanTop(segment.startOffset, top)
                                recordSpanBottom(segment.endOffset, top + coords.size.height + bottomPad)
                            },
                    ) {
                        EditorMarkdownCodeCard(
                            segment.language.ifBlank { "纯文本" },
                            segment.code,
                            onBodyClick = { onEditAt(segment.startOffset) },
                        )
                    }
                }
                is ReadSegment.Divider -> {
                    val pad = 8.dp
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = pad)
                            .clickable { onEditAt(segment.startOffset) }
                            .onGloballyPositioned { coords ->
                                val top = coords.positionInParent().y
                                recordSpanTop(segment.startOffset, top)
                                recordSpanBottom(segment.startOffset + 1, top + coords.size.height)
                            },
                    ) {
                        HorizontalDivider(thickness = 0.5.dp, color = subtleBorderColor(colors))
                    }
                }
            }
        }
    }
}

@Composable
private fun TaskReadRow(
    segment: ReadSegment.TaskItem,
    bodyStyle: androidx.compose.ui.text.TextStyle,
    colors: androidx.compose.material3.ColorScheme,
    renderer: NoteLineRenderer,
    haptic: androidx.compose.ui.hapticfeedback.HapticFeedback,
    onToggleTask: (Int) -> Unit,
    onEditAt: (Int) -> Unit,
    recordSpanTop: (Int, Float) -> Unit,
    recordSpanBottom: (Int, Float) -> Unit,
) {
    val density = LocalDensity.current
    val indent = (segment.indentLevel * 16).dp
    val lineHeight = bodyStyle.lineHeight.takeIf { it.isSpecified } ?: (bodyStyle.fontSize * 1.55f)
    val firstLineHeightDp = with(density) { lineHeight.toDp() }
    val contentStyle = (if (segment.checked) {
        bodyStyle.copy(color = colors.onSurfaceVariant, textDecoration = TextDecoration.LineThrough)
    } else bodyStyle).copy(lineHeight = lineHeight)
    val rendered = remember(segment.content, renderer) {
        wrapLongAsciiRuns(renderer.render(segment.content, -1), segment.content)
    }
    var layout by remember(segment.content) { mutableStateOf<TextLayoutResult?>(null) }
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = indent)
            .onGloballyPositioned { coords ->
                val top = coords.positionInParent().y
                recordSpanTop(segment.lineStartOffset, top)
                recordSpanBottom(segment.lineEndOffset, top + coords.size.height)
            },
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier
                .size(
                    width = 28.dp,
                    height = firstLineHeightDp.coerceAtLeast(28.dp),
                )
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleTask(segment.lineStartOffset)
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            val boxColor = if (segment.checked) colors.primary else colors.outline
            val fill = if (segment.checked) colors.primary else androidx.compose.ui.graphics.Color.Transparent
            Box(
                Modifier
                    .size(18.dp)
                    .drawBehind {
                        drawRoundRect(fill, cornerRadius = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()))
                        if (!segment.checked) {
                            drawRoundRect(
                                boxColor,
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()),
                                style = Stroke(width = 1.5.dp.toPx()),
                            )
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (segment.checked) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(14.dp), tint = colors.onPrimary)
                }
            }
        }
        Text(
            rendered.text,
            Modifier
                .padding(start = 8.dp)
                .weight(1f)
                .defaultMinSize(minHeight = firstLineHeightDp)
                .pointerInput(segment) {
                    detectTapGestures { offset ->
                        val display = layout?.getOffsetForPosition(offset)?.coerceAtLeast(0) ?: 0
                        val local = rendered.offsetMapping.transformedToOriginal(display)
                        onEditAt(segment.contentStartOffset + local)
                    }
                },
            style = contentStyle,
            onTextLayout = { layout = it },
        )
    }
}