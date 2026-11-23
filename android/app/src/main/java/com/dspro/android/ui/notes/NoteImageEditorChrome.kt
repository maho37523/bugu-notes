package com.dspro.android.ui.notes

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.ImageLayoutMath
import kotlin.math.abs
import kotlin.math.roundToInt

internal data class ImageChromeLayout(
    val imageLeft: Float,
    val imageTop: Float,
    val imageRight: Float,
    val imageBottom: Float,
    val containerWidth: Float,
)

@Composable
internal fun NoteImageEditorChrome(
    layout: ImageChromeLayout,
    selection: ImageSpanSelection,
    document: NoteDocument,
    onDismiss: () -> Unit,
    imageToolbar: @Composable (ImageSpanSelection, Modifier) -> Unit,
) {
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val liveReference = remember(document.markdown, selection.start) {
        com.dspro.android.data.notes.NoteAttachmentMarkdown.references(document.markdown)
            .firstOrNull { selection.start in it.start until it.end }
    }
    val container = layout.containerWidth.coerceAtLeast(1f)
    val initialFraction = ImageLayoutMath.widthPercentToFraction(liveReference?.widthPercent ?: 100)
    val initialBias = liveReference?.resolvedHorizontalBias() ?: 0f
    var previewFraction by remember(selection) { mutableFloatStateOf(initialFraction) }
    var previewBias by remember(selection) { mutableFloatStateOf(initialBias) }
    var previewPercent by remember(selection) { mutableIntStateOf(liveReference?.widthPercent ?: 100) }
    var showCapsule by remember { mutableStateOf(false) }
    val baselineLeftPx = remember(selection) { ImageLayoutMath.leftPx(container, initialFraction, initialBias) }

    LaunchedEffect(document.revision, liveReference?.widthPercent, liveReference?.horizontalBias) {
        previewFraction = ImageLayoutMath.widthPercentToFraction(liveReference?.widthPercent ?: 100)
        previewBias = liveReference?.resolvedHorizontalBias() ?: 0f
        previewPercent = liveReference?.widthPercent ?: 100
    }

    val imageWidthPx = ImageLayoutMath.imageWidthPx(container, previewFraction)
    val leftPx = ImageLayoutMath.leftPx(container, previewFraction, previewBias)
    val imageLeft = layout.imageLeft + (leftPx - baselineLeftPx)
    val imageTop = layout.imageTop
    val imageHeight = (layout.imageBottom - layout.imageTop).coerceAtLeast(1f)

    fun persistLayout() {
        val spanSource = liveReference?.let { document.markdown.substring(it.start, it.end) } ?: selection.source
        val layout = ImageLayoutMath.serializeLayout(previewFraction, previewBias)
        document.setImageLayout(
            selection.start,
            spanSource,
            layout.widthPercent,
            layout.horizontalBias,
            document.revision,
        )
    }

    Box(Modifier) {
        Box(
            Modifier
                .offset { IntOffset(imageLeft.roundToInt(), imageTop.roundToInt()) }
                .width(with(density) { imageWidthPx.toDp() })
                .height(with(density) { imageHeight.toDp() })
                .pointerInput(selection, container) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var locked = false
                        var totalX = 0f
                        var totalY = 0f
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                if (locked) persistLayout()
                                break
                            }
                            val dx = change.positionChange().x
                            val dy = change.positionChange().y
                            if (!locked) {
                                totalX += dx
                                totalY += dy
                                if (previewFraction < 1f - 0.01f &&
                                    abs(totalX) > touchSlop && abs(totalX) > abs(totalY)
                                ) {
                                    locked = true
                                    change.consume()
                                }
                            } else {
                                change.consume()
                                val bias = ImageLayoutMath.applyHorizontalDrag(container, previewFraction, previewBias, dx)
                                val snapped = ImageLayoutMath.snapBias(bias) ?: bias
                                previewBias = snapped
                                previewPercent = ImageLayoutMath.fractionToWidthPercent(previewFraction)
                            }
                        }
                    }
                },
        )
        Box(
            Modifier
                .offset {
                    IntOffset(
                        (imageLeft + imageWidthPx - with(density) { 22.dp.toPx() }).roundToInt(),
                        (imageTop + imageHeight / 2f - with(density) { 24.dp.toPx() }).roundToInt(),
                    )
                }
                .width(44.dp)
                .height(48.dp)
                .pointerInput(selection, container) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        showCapsule = true
                        down.consume()
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                showCapsule = false
                                persistLayout()
                                break
                            }
                            val dx = change.positionChange().x
                            if (dx != 0f) {
                                change.consume()
                                val resized = ImageLayoutMath.applyRightHandleDrag(
                                    container,
                                    previewFraction,
                                    previewBias,
                                    dx,
                                )
                                previewFraction = resized.widthFraction
                                previewBias = resized.horizontalBias
                                previewPercent = ImageLayoutMath.fractionToWidthPercent(previewFraction)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .width(4.dp)
                    .fillMaxHeight(0.4f)
                    .background(
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.75f),
                        RoundedCornerShape(2.dp),
                    ),
            )
        }
        if (showCapsule) {
            Surface(
                modifier = Modifier
                    .offset {
                        IntOffset(
                            (imageLeft + imageWidthPx - with(density) { 56.dp.toPx() }).roundToInt(),
                            (imageTop + with(density) { 6.dp.toPx() }).roundToInt(),
                        )
                    }
                    .clickable {
                        previewFraction = 1f
                        previewBias = 0.5f
                        previewPercent = 100
                        persistLayout()
                        showCapsule = false
                    },
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
            ) {
                Text(
                    "$previewPercent%",
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
        imageToolbar(
            selection,
            Modifier
                .offset {
                    IntOffset(
                        layout.imageLeft.roundToInt(),
                        layout.imageBottom.roundToInt(),
                    )
                }
                .width(with(density) { container.toDp() }),
        )
    }
}