package com.dspro.android.ui.notes

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.zIndex
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.AttachmentImage
import com.dspro.android.data.notes.ImageLayoutMath
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.data.notes.NoteDocBlock
import com.dspro.android.ui.LocalImageDecode
import com.dspro.android.ui.LongImageTilePlanner
import com.dspro.android.ui.hairlineStroke
import com.dspro.android.ui.paperSecondaryText
import com.dspro.android.ui.subtleBorderColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal val ImageBlockShape = RoundedCornerShape(8.dp)

@Composable
internal fun NoteDocImageBlock(
    block: NoteDocBlock.ImageBlock,
    row: AttachmentEntity?,
    files: NoteAttachmentFiles?,
    document: NoteDocument,
    containerWidthPx: Int,
    selected: Boolean,
    ghost: Boolean,
    globalDraggingId: String?,
    globalIsResizing: Boolean,
    flowCoords: LayoutCoordinates?,
    modifier: Modifier = Modifier,
    onPersistWidth: (widthPercent: Int) -> Unit,
    onSelect: () -> Unit,
    onOpenGallery: () -> Unit,
    onResizingChanged: (Boolean) -> Unit,
    onDragStart: (Offset) -> Unit,
    onDragMove: (Offset) -> Unit,
    onDragEnd: (committed: Boolean) -> Unit,
    onThumbBitmap: (ImageBitmap?) -> Unit,
    onImageFramePositioned: (LayoutCoordinates) -> Unit = {},
) {
    val density = LocalDensity.current
    val container = containerWidthPx.toFloat().coerceAtLeast(1f)
    val maxPreviewHeightPx = with(density) { 560.dp.toPx() }
    val path = row?.let { files?.file(it)?.path }
    val probe = remember(path) {
        path?.let { runCatching { LongImageTilePlanner.probeFile(it) }.getOrNull() }
    }
    var liveWidthFraction by remember(block.id) { mutableFloatStateOf(block.clampedWidthFraction()) }
    var isResizing by remember(block.id) { mutableStateOf(false) }
    LaunchedEffect(block.widthFraction, block.alignment, document.revision) {
        if (!isResizing) liveWidthFraction = block.clampedWidthFraction()
    }
    val fraction = if (isResizing) liveWidthFraction else block.clampedWidthFraction()
    val bias = block.clampedBias()
    val logical = probe?.logical
    val longForCrop = probe?.isLongImage == true
    val (boxWidthPx, boxHeightPx) = logical?.let {
        ImageLayoutMath.blockBoxPx(
            container,
            fraction,
            it.width,
            it.height,
            maxPreviewHeightPx,
            longForCrop,
        )
    } ?: (ImageLayoutMath.imageWidthPx(container, fraction) to maxPreviewHeightPx.coerceAtMost(120f))
    val boxWidth = with(density) { boxWidthPx.toDp() }
    val boxHeight = with(density) { boxHeightPx.toDp() }
    val align = when {
        fraction >= 0.99f -> Alignment.Center
        bias >= 0.67f -> Alignment.CenterEnd
        bias <= 0.33f -> Alignment.CenterStart
        else -> Alignment.Center
    }
    fun persistWidth() {
        onPersistWidth(ImageLayoutMath.fractionToWidthPercent(liveWidthFraction))
    }
    val tiled = probe?.let {
        it.isLongImage && (it.logical.height.toFloat() / it.logical.width.coerceAtLeast(1) > 2.8f || it.logical.height > 3000)
    } == true
    val alpha = if (ghost) 0.22f else 1f
    val placeholderBorder = if (ghost) {
        Modifier.border(BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)), ImageBlockShape)
    } else Modifier
    var imageBoxCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var handleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val scheme = MaterialTheme.colorScheme
    val handleCore = scheme.onSurface
    val handleHalo = scheme.surface
    val handleOnStart = block.alignment == AttachmentAlignment.RIGHT
    val handleAlign = if (handleOnStart) Alignment.CenterStart else Alignment.CenterEnd

    val latestSelected by rememberUpdatedState(selected)
    val latestDraggingId by rememberUpdatedState(globalDraggingId)
    val latestIsResizing by rememberUpdatedState(isResizing || globalIsResizing)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnOpenGallery by rememberUpdatedState(onOpenGallery)
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragMove by rememberUpdatedState(onDragMove)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    val latestImageBoxCoords by rememberUpdatedState(imageBoxCoords)
    val latestFlowCoords by rememberUpdatedState(flowCoords)
    val latestHandleCoords by rememberUpdatedState(handleCoords)
    val latestAlignment by rememberUpdatedState(block.alignment)

    fun setResizing(active: Boolean) {
        isResizing = active
        onResizingChanged(active)
    }

    fun Modifier.stableResizeHandle(): Modifier = pointerInput(block.id, "resize") {
        var startWidthPx = 0f
        var startWindowX = 0f
        detectDragGestures(
            onDragStart = { startOffset ->
                val coords = latestHandleCoords ?: return@detectDragGestures
                liveWidthFraction = block.clampedWidthFraction()
                startWidthPx = ImageLayoutMath.imageWidthPx(container, liveWidthFraction)
                startWindowX = coords.localToWindow(startOffset).x
                setResizing(true)
            },
            onDrag = { change, _ ->
                change.consume()
                val coords = latestHandleCoords ?: return@detectDragGestures
                val currentWindowX = coords.localToWindow(change.position).x
                val rawDeltaX = currentWindowX - startWindowX
                liveWidthFraction = ImageLayoutMath.widthFractionFromAlignedHandleDrag(
                    container,
                    startWidthPx,
                    latestAlignment,
                    rawDeltaX,
                )
            },
            onDragEnd = {
                setResizing(false)
                persistWidth()
            },
            onDragCancel = {
                liveWidthFraction = block.clampedWidthFraction()
                setResizing(false)
            },
        )
    }

    val selectionBorder = if (selected && !ghost) {
        Modifier.border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f)), ImageBlockShape)
    } else if (!ghost) {
        Modifier.border(hairlineStroke(subtleBorderColor(scheme)), ImageBlockShape)
    } else Modifier

    val imageFrameModifier = Modifier.size(boxWidth, boxHeight)
    Box(modifier.fillMaxWidth(), contentAlignment = align) {
        Box(
            imageFrameModifier
                .onGloballyPositioned {
                    imageBoxCoords = it
                    onImageFramePositioned(it)
                }
                .pointerInput(block.id, "tap") {
                    detectTapGestures(
                        onTap = {
                            if (!latestSelected) latestOnSelect()
                        },
                        onDoubleTap = { latestOnOpenGallery() },
                    )
                }
                .pointerInput(block.id, "reorder") {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { startOffset ->
                            if (latestDraggingId != null || latestIsResizing) return@detectDragGesturesAfterLongPress
                            val flow = latestFlowCoords ?: return@detectDragGesturesAfterLongPress
                            val box = latestImageBoxCoords ?: return@detectDragGesturesAfterLongPress
                            latestOnDragStart(flow.localPositionOf(box, startOffset))
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val flow = latestFlowCoords ?: return@detectDragGesturesAfterLongPress
                            val box = latestImageBoxCoords ?: return@detectDragGesturesAfterLongPress
                            latestOnDragMove(flow.localPositionOf(box, change.position))
                        },
                        onDragEnd = { latestOnDragEnd(true) },
                        onDragCancel = { latestOnDragEnd(false) },
                    )
                },
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .alpha(alpha)
                    .clip(ImageBlockShape)
                    .then(placeholderBorder)
                    .then(selectionBorder),
            ) {
            when {
                path == null || probe == null || !probe.valid -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            AttachmentImage.unavailableLabel(row == null, null),
                            color = MaterialTheme.colorScheme.paperSecondaryText,
                        )
                    }
                }
                tiled -> {
                    val tiles = remember(probe, boxWidthPx) {
                        LongImageTilePlanner.fullscreenTiles(probe, boxWidthPx.roundToInt())
                    }
                    Column(Modifier.fillMaxSize()) {
                        tiles.forEach { plan ->
                            @Suppress("ProduceStateDoesNotAssignValue")
                            val bitmap by produceState<android.graphics.Bitmap?>(null, path, plan) {
                                value = withContext(Dispatchers.IO) {
                                    LocalImageDecode.decodeTile(path, plan, probe.rawWidth)
                                }
                            }
                            val tileHeight = with(density) { plan.displayHeight.toDp() }
                            if (bitmap == null) {
                                Box(Modifier.fillMaxWidth().height(tileHeight), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(Modifier.height(20.dp).width(20.dp))
                                }
                            } else {
                                Image(
                                    bitmap!!.asImageBitmap(),
                                    block.alt,
                                    Modifier.fillMaxWidth().height(tileHeight),
                                    contentScale = ContentScale.Crop,
                                )
                            }
                        }
                    }
                }
                else -> {
                    @Suppress("ProduceStateDoesNotAssignValue")
                    val bitmap by produceState<android.graphics.Bitmap?>(null, path) {
                        value = withContext(Dispatchers.IO) {
                            row?.let { r -> files?.let { f -> AttachmentImage.decodeBitmap(f, r, 1400).first } }
                        }
                    }
                    LaunchedEffect(bitmap) {
                        onThumbBitmap(bitmap?.asImageBitmap())
                    }
                    if (bitmap == null) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.height(20.dp).width(20.dp))
                        }
                    } else {
                        Image(
                            bitmap!!.asImageBitmap(),
                            block.alt,
                            Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
                if (isResizing) {
                    val percent = ImageLayoutMath.fractionToWidthPercent(liveWidthFraction)
                    Text(
                        "$percent%",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(4.dp)
                            .background(
                                MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
                                RoundedCornerShape(999.dp),
                            )
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            if (selected && !ghost && globalDraggingId == null) {
                Box(
                    Modifier
                        .align(handleAlign)
                        .padding(horizontal = 8.dp)
                        .zIndex(5f)
                        .size(width = 48.dp, height = 64.dp)
                        .onGloballyPositioned { handleCoords = it }
                        .systemGestureExclusion { coords ->
                            Rect(0f, 0f, coords.size.width.toFloat(), coords.size.height.toFloat())
                        }
                        .stableResizeHandle(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .width(10.dp)
                            .height(44.dp)
                            .shadow(4.dp, RoundedCornerShape(999.dp))
                            .background(handleHalo, RoundedCornerShape(999.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .width(5.dp)
                                .height(38.dp)
                                .background(handleCore, RoundedCornerShape(999.dp)),
                        )
                    }
                }
            }
        }
    }
}