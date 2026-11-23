package com.dspro.android.ui.notes

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.AttachmentImage
import com.dspro.android.data.notes.ImageLayoutMath
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.data.notes.NoteBlockDocument
import com.dspro.android.data.notes.NoteDocBlock
import com.dspro.android.data.notes.ParagraphDropSlot
import com.dspro.android.ui.LocalImageDecode
import com.dspro.android.ui.LongImageTilePlanner
import com.dspro.android.ui.paperSecondaryText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

private val ImageBlockShape = RoundedCornerShape(8.dp)

@Composable
internal fun NoteBlockFlowBody(
    document: NoteDocument,
    attachments: List<AttachmentEntity>,
    files: NoteAttachmentFiles?,
    isEditing: Boolean,
    focusBody: Boolean,
    onFocusApplied: () -> Unit,
    onEditAt: (Int?) -> Unit,
    modifier: Modifier = Modifier,
    onFocus: (Boolean) -> Unit = {},
    imageSelection: ImageSpanSelection? = null,
    onImageSelection: (ImageSpanSelection?) -> Unit = {},
    onDetachImage: (String) -> Unit = {},
    onOpenGallery: (Int) -> Unit = {},
    onDragEdgeScroll: (fingerY: Float) -> Unit = {},
    onImageDragActive: (Boolean) -> Unit = {},
    onEnterImageEditMode: () -> Unit = {},
) {
    val style = MaterialTheme.typography.bodyLarge
    val colors = MaterialTheme.colorScheme
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    var blocks by remember(document) { mutableStateOf(NoteBlockDocument.parse(document.markdown)) }
    LaunchedEffect(document.revision) {
        blocks = NoteBlockDocument.parse(document.markdown)
    }
    val attachmentsById = remember(attachments) { attachments.associateBy { it.id } }
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val containerWidthPx = with(density) { (configuration.screenWidthDp.dp - EditorHorizontalPaddingDp.dp * 2).roundToPx() }
        .coerceAtLeast(1)
    var draggingImageId by remember { mutableStateOf<String?>(null) }
    var dropSlot by remember { mutableStateOf<ParagraphDropSlot?>(null) }
    var dropLineY by remember { mutableFloatStateOf(0f) }
    var flowTopY by remember { mutableFloatStateOf(0f) }
    val flowWidthPx = with(density) { containerWidthPx.toFloat() }
    val blockBoundsInFlow = remember { mutableStateMapOf<String, Rect>() }
    val thumbBitmaps = remember { mutableStateMapOf<String, ImageBitmap>() }
    val slots = remember(blocks, draggingImageId) {
        draggingImageId?.let { NoteBlockDocument.buildParagraphDropSlots(blocks, it) }.orEmpty()
    }
    val slotCenters = remember { mutableStateOf<Map<ParagraphDropSlot, Float>>(emptyMap()) }
    val textLayouts = remember { mutableStateOf<Map<String, TextLayoutResult>>(emptyMap()) }
    val textBlockTops = remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var dragFingerYInFlow by remember { mutableFloatStateOf(0f) }
    var isResizingImage by remember { mutableStateOf(false) }
    val animatedDropLine by animateFloatAsState(dropLineY, label = "dropLine")
    val view = LocalView.current
    val safeInsetPx = with(density) { 12.dp.toPx() }
    val toolbarReservePx = with(density) { 52.dp.toPx() }
    val toolbarHeightPx = with(density) { 38.dp.toPx() }
    val toolbarGapPx = with(density) { 8.dp.toPx() }

    val selectedImageId = imageSelection?.let {
        NoteBlockDocument.imageBlockIdAtOffset(document.markdown, it.start)
    }

    LaunchedEffect(draggingImageId) {
        onImageDragActive(draggingImageId != null)
    }

    LaunchedEffect(draggingImageId, slots, textLayouts.value, textBlockTops.value, blocks) {
        if (draggingImageId == null) return@LaunchedEffect
        val mapping = mutableMapOf<ParagraphDropSlot, Float>()
        slots.forEach { slot ->
            val textBlock = blocks.filterIsInstance<NoteDocBlock.TextBlock>().firstOrNull { it.id == slot.textBlockId }
                ?: return@forEach
            val layout = textLayouts.value[slot.textBlockId] ?: return@forEach
            val top = textBlockTops.value[slot.textBlockId] ?: return@forEach
            mapping[slot] = dropSlotYInRoot(slot, textBlock.text, layout, top)
        }
        if (mapping.isNotEmpty()) slotCenters.value = mapping
    }

    fun commit(next: List<NoteDocBlock>, selection: TextRange = document.value.selection) {
        blocks = next
        val text = NoteBlockDocument.serialize(next)
        if (text != document.markdown) {
            val end = selection.end.coerceIn(0, text.length)
            document.edit(TextFieldValue(text, TextRange(end, end)))
        }
    }

    fun selectImage(imageId: String) {
        val span = NoteBlockDocument.imageReferenceSpan(blocks, imageId) ?: return
        onImageSelection(ImageSpanSelection(span.first, span.second, document.revision))
    }

    Box(modifier.fillMaxWidth().padding(horizontal = EditorHorizontalPaddingDp.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .onGloballyPositioned { flowTopY = it.positionInRoot().y },
        ) {
            blocks.forEach { block ->
                when (block) {
                    is NoteDocBlock.TextBlock -> {
                        if (isEditing) {
                            var field by remember(block.id) {
                                mutableStateOf(TextFieldValue(block.text, TextRange(block.text.length)))
                            }
                            LaunchedEffect(block.text, document.revision) {
                                if (field.text != block.text) {
                                    field = field.copy(text = block.text)
                                }
                            }
                            BasicTextField(
                                value = field,
                                onValueChange = { next ->
                                    field = next
                                    document.blockFlowCaret = block.id to next.selection.start
                                    val index = blocks.indexOfFirst { it.id == block.id }
                                    if (index < 0) return@BasicTextField
                                    val nextBlocks = blocks.toMutableList()
                                    nextBlocks[index] = block.copy(text = next.text)
                                    commit(nextBlocks)
                                },
                                textStyle = style.copy(color = colors.onBackground),
                                cursorBrush = SolidColor(colors.primary),
                                onTextLayout = { layout ->
                                    textLayouts.value = textLayouts.value + (block.id to layout)
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 24.dp)
                                    .onFocusChanged { state ->
                                        if (state.isFocused) {
                                            onImageSelection(null)
                                            document.blockFlowCaret = block.id to field.selection.start
                                            onFocus(true)
                                        }
                                    }
                                    .onGloballyPositioned { coords ->
                                        textBlockTops.value = textBlockTops.value + (block.id to coords.positionInRoot().y)
                                    },
                            )
                        } else if (block.text.isNotEmpty()) {
                            Text(
                                block.text,
                                style = style,
                                color = colors.onBackground,
                                modifier = Modifier.pointerInput(block.id) {
                                    detectTapGestures {
                                        onImageSelection(null)
                                        onEditAt(null)
                                    }
                                },
                            )
                        }
                    }
                    is NoteDocBlock.ImageBlock -> {
                        val row = attachmentsById[block.attachmentId]
                        val selected = selectedImageId == block.id
                        val ghost = draggingImageId == block.id
                        var resizingThis by remember(block.id) { mutableStateOf(false) }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { coords ->
                                    val p = coords.positionInParent()
                                    val size = coords.size
                                    blockBoundsInFlow[block.id] = Rect(
                                        p.x,
                                        p.y,
                                        p.x + size.width,
                                        p.y + size.height,
                                    )
                                },
                        ) {
                            NoteDocImageBlock(
                                block = block,
                                row = row,
                                files = files,
                                document = document,
                                containerWidthPx = containerWidthPx,
                                selected = selected,
                                ghost = ghost,
                                globalDraggingId = draggingImageId,
                                globalIsResizing = isResizingImage,
                                modifier = Modifier.fillMaxWidth(),
                                onResizingChanged = { resizing ->
                                    resizingThis = resizing
                                    isResizingImage = resizing
                                },
                                onPersistWidth = { percent ->
                                    NoteBlockDocument.withImageWidthFraction(
                                        blocks,
                                        block.id,
                                        ImageLayoutMath.widthPercentToFraction(percent),
                                    )?.let { commit(it) }
                                },
                                onSelect = {
                                    if (!isEditing) onEnterImageEditMode()
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    selectImage(block.id)
                                },
                                onOpenGallery = {
                                    focusManager.clearFocus()
                                    keyboard?.hide()
                                    val index = attachments.filter { it.mime.startsWith("image/") }
                                        .indexOfFirst { it.id == block.attachmentId }.coerceAtLeast(0)
                                    onOpenGallery(index)
                                },
                                onDragStart = {
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    draggingImageId = block.id
                                    selectImage(block.id)
                                },
                                onDragMove = { fingerYRoot ->
                                    dragFingerYInFlow = fingerYRoot - flowTopY
                                    val nearest = slotCenters.value.minByOrNull { abs(it.value - fingerYRoot) }
                                    if (nearest != null) {
                                        dropSlot = nearest.key
                                        dropLineY = nearest.value
                                    }
                                    onDragEdgeScroll(fingerYRoot)
                                },
                                onDragEnd = { committed ->
                                    if (committed) {
                                        val target = dropSlot
                                        val dragging = draggingImageId
                                        if (dragging != null && target != null) {
                                            NoteBlockDocument.moveImageToParagraphSlot(blocks, dragging, target)?.let { commit(it) }
                                        }
                                    }
                                    draggingImageId = null
                                    dropSlot = null
                                    dropLineY = 0f
                                },
                                onThumbBitmap = { bmp ->
                                    if (bmp != null) thumbBitmaps[block.id] = bmp else thumbBitmaps.remove(block.id)
                                },
                            )
                        }
                    }
                }
            }
        }

        val overlaySelected = selectedImageId?.let { id ->
            blocks.filterIsInstance<NoteDocBlock.ImageBlock>().firstOrNull { it.id == id }
        }
        if (
            overlaySelected != null &&
            draggingImageId == null &&
            !isResizingImage &&
            imageSelection != null
        ) {
            val bounds = blockBoundsInFlow[overlaySelected.id]
            if (bounds != null) {
                val placeAbove = bounds.top >= toolbarReservePx
                val yPx = if (placeAbove) {
                    bounds.top - toolbarGapPx - toolbarHeightPx
                } else {
                    bounds.bottom + toolbarGapPx
                }
                val centerXPx = (bounds.left + bounds.width / 2f).coerceIn(safeInsetPx, flowWidthPx - safeInsetPx)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(20f)
                        .offset { IntOffset(0, yPx.roundToInt()) },
                    contentAlignment = Alignment.TopCenter,
                ) {
                    Box(
                        Modifier.graphicsLayer { translationX = centerXPx - flowWidthPx / 2f },
                    ) {
                        NoteImageBlockCapsuleToolbar(
                            activeAlignment = overlaySelected.alignment,
                            onAlign = { align ->
                                NoteBlockDocument.withImageAlignment(blocks, overlaySelected.id, align)?.let { commit(it) }
                            },
                            onDelete = { onDetachImage(overlaySelected.id) },
                        )
                    }
                }
            }
        }

        if (draggingImageId != null && animatedDropLine > 0f) {
            val lineY = (animatedDropLine - flowTopY).roundToInt()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .graphicsLayer { translationY = lineY.toFloat() }
                    .zIndex(15f)
                    .padding(horizontal = 12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(colors.primary, RoundedCornerShape(5.dp)),
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(2.dp)
                            .background(colors.primary.copy(alpha = 0.92f)),
                    )
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(colors.primary, RoundedCornerShape(5.dp)),
                    )
                }
            }
        }

        draggingImageId?.let { draggingId ->
            val thumb = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().firstOrNull { it.id == draggingId }
            val bmp = thumbBitmaps[draggingId]
            if (thumb != null) {
                val maxW = with(density) { 160.dp.toPx() }
                val maxH = with(density) { 120.dp.toPx() }
                val aspect = bmp?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: (4f / 3f)
                val (thumbW, thumbH) = if (aspect >= maxW / maxH) {
                    maxW to (maxW / aspect)
                } else {
                    (maxH * aspect) to maxH
                }
                val thumbHeightPx = thumbH
                Box(
                    Modifier
                        .fillMaxWidth()
                        .zIndex(30f)
                        .graphicsLayer {
                            translationY = dragFingerYInFlow - thumbHeightPx / 2f
                            alpha = 0.92f
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (bmp != null) {
                        Image(
                            bmp,
                            thumb.alt,
                            Modifier
                                .width(with(density) { thumbW.toDp() })
                                .height(with(density) { thumbH.toDp() })
                                .shadow(12.dp, ImageBlockShape)
                                .border(
                                    BorderStroke(1.5.dp, colors.primary.copy(alpha = 0.45f)),
                                    ImageBlockShape,
                                )
                                .clip(ImageBlockShape),
                            contentScale = ContentScale.Crop,
                        )
                    } else {
                        Box(
                            Modifier
                                .width(with(density) { thumbW.toDp() })
                                .height(with(density) { thumbH.toDp() })
                                .shadow(12.dp, ImageBlockShape)
                                .background(colors.surfaceContainerHigh, ImageBlockShape),
                        )
                    }
                }
            }
        }
    }
}

private fun dropSlotYInRoot(
    slot: ParagraphDropSlot,
    text: String,
    layout: TextLayoutResult,
    blockTopInRoot: Float,
): Float {
    val safeLen = layout.layoutInput.text.length.coerceAtLeast(1)
    return when (slot.afterParagraphIndex) {
        -1 -> blockTopInRoot + layout.getLineTop(0)
        else -> {
            val offsets = NoteBlockDocument.paragraphInsertOffsets(text)
            val charOff = offsets.getOrElse(slot.afterParagraphIndex) { text.length }
                .coerceIn(0, (safeLen - 1).coerceAtLeast(0))
            val line = layout.getLineForOffset(charOff)
            blockTopInRoot + layout.getLineBottom(line)
        }
    }
}

@Composable
private fun NoteDocImageBlock(
    block: NoteDocBlock.ImageBlock,
    row: AttachmentEntity?,
    files: NoteAttachmentFiles?,
    document: NoteDocument,
    containerWidthPx: Int,
    selected: Boolean,
    ghost: Boolean,
    globalDraggingId: String?,
    globalIsResizing: Boolean,
    modifier: Modifier = Modifier,
    onPersistWidth: (widthPercent: Int) -> Unit,
    onSelect: () -> Unit,
    onOpenGallery: () -> Unit,
    onResizingChanged: (Boolean) -> Unit,
    onDragStart: () -> Unit,
    onDragMove: (Float) -> Unit,
    onDragEnd: (committed: Boolean) -> Unit,
    onThumbBitmap: (ImageBitmap?) -> Unit,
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
    var boxTopInRoot by remember { mutableFloatStateOf(0f) }
  var handleCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }

    val handleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
    val handleStroke = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
    val handleOnStart = block.alignment == AttachmentAlignment.RIGHT
    val handleAlign = if (handleOnStart) Alignment.CenterStart else Alignment.CenterEnd
    val handlePadding = Modifier.padding(
        start = if (handleOnStart) 4.dp else 0.dp,
        end = if (handleOnStart) 0.dp else 4.dp,
    )

    val latestSelected by rememberUpdatedState(selected)
    val latestDraggingId by rememberUpdatedState(globalDraggingId)
    val latestIsResizing by rememberUpdatedState(isResizing || globalIsResizing)
    val latestOnSelect by rememberUpdatedState(onSelect)
    val latestOnOpenGallery by rememberUpdatedState(onOpenGallery)
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragMove by rememberUpdatedState(onDragMove)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    val latestBoxTop by rememberUpdatedState(boxTopInRoot)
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
    } else Modifier

    Box(modifier.fillMaxWidth(), contentAlignment = align) {
        Box(
            Modifier
                .size(boxWidth, boxHeight)
                .alpha(alpha)
                .clip(ImageBlockShape)
                .then(placeholderBorder)
                .then(selectionBorder)
                .onGloballyPositioned { boxTopInRoot = it.positionInRoot().y }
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
                        onDragStart = {
                            if (latestDraggingId != null || latestIsResizing) return@detectDragGesturesAfterLongPress
                            latestOnDragStart()
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            latestOnDragMove(latestBoxTop + change.position.y)
                        },
                        onDragEnd = { latestOnDragEnd(true) },
                        onDragCancel = { latestOnDragEnd(false) },
                    )
                },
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
            if (selected && !ghost) {
                Box(
                    Modifier
                        .align(handleAlign)
                        .then(handlePadding)
                        .zIndex(2f)
                        .size(width = 44.dp, height = 56.dp)
                        .onGloballyPositioned { handleCoords = it }
                        .systemGestureExclusion { coords ->
                            Rect(0f, 0f, coords.size.width.toFloat(), coords.size.height.toFloat())
                        }
                        .stableResizeHandle(),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .width(4.dp)
                            .height(32.dp)
                            .shadow(2.dp, RoundedCornerShape(999.dp))
                            .background(handleColor, RoundedCornerShape(999.dp))
                            .border(BorderStroke(1.5.dp, handleStroke), RoundedCornerShape(999.dp)),
                    )
                }
            }
        }
    }
}