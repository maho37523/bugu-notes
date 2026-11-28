package com.dspro.android.ui.notes

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.dspro.android.ui.PaperEaseOut
import com.dspro.android.ui.PaperMotionPolicy

@Composable
internal fun TaskReadRow(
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
    val canonicalStyle = canonicalPaperBodyStyle(bodyStyle)
    val lineHeightDp = with(density) { canonicalStyle.lineHeight.toDp() }
    val rowVPad = 3.dp
    val boxSize = 18.dp
    val boxShape = RoundedCornerShape(5.dp)
    val contentStyle = if (segment.checked) {
        canonicalStyle.copy(color = colors.onSurfaceVariant, textDecoration = TextDecoration.LineThrough)
    } else {
        canonicalStyle
    }
    val rendered = remember(segment.content, renderer) {
        wrapLongAsciiRuns(renderer.render(segment.content, -1), segment.content)
    }
    var layout by remember(segment.content) { mutableStateOf<TextLayoutResult?>(null) }
    val uncheckedBorder = colors.onSurfaceVariant.copy(alpha = 0.72f)
    val boxStroke by animateColorAsState(
        if (segment.checked) colors.primary else uncheckedBorder,
        tween(PaperMotionPolicy.MICRO_MS, easing = PaperEaseOut),
        label = "taskBoxColor",
    )
    val checkTop = rowVPad + computeTaskCheckboxTopOffsetDp(lineHeightDp.value, boxSize.value).dp
    val indent = (segment.indentLevel * 16).dp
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
                .size(width = 30.dp, height = lineHeightDp + rowVPad * 2)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleTask(segment.lineStartOffset)
                },
        ) {
            Box(
                Modifier
                    .padding(top = checkTop)
                    .size(boxSize)
                    .clip(boxShape)
                    .then(
                        if (segment.checked) {
                            Modifier.background(colors.primary)
                        } else {
                            Modifier.border(1.5.dp, boxStroke, boxShape)
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                if (segment.checked) {
                    Icon(Icons.Rounded.Check, null, Modifier.size(13.dp), tint = colors.onPrimary)
                }
            }
        }
        Text(
            rendered.text,
            Modifier
                .weight(1f)
                .padding(vertical = rowVPad)
                .defaultMinSize(minHeight = lineHeightDp)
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