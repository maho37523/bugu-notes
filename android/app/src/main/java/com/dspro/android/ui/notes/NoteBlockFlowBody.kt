package com.dspro.android.ui.notes

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalLayoutDirection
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
import com.dspro.android.data.notes.ImageBlockFlowAnchor
import com.dspro.android.data.notes.ImageLayoutMath
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.data.notes.NoteAttachmentMarkdown
import com.dspro.android.data.notes.NoteBlockDocument
import com.dspro.android.data.notes.NoteDocBlock
import com.dspro.android.data.notes.ImageDropTarget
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
    editorViewportInWindow: Rect? = null,
    measuredToolbarWidthPx: Float = 0f,
    onImageToolbarOverlay: (ImageBlockToolbarOverlay?) -> Unit = {},
    topChromeBottomInWindow: Float = 0f,
    bottomChromeTopInWindow: Float = Float.MAX_VALUE,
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
    var dropTarget by remember { mutableStateOf<ImageDropTarget?>(null) }
    var dropLineYInFlow by remember { mutableFloatStateOf(0f) }
    var flowCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val flowWidthPx = with(density) { containerWidthPx.toFloat() }
    val blockBoundsInFlow = remember { mutableStateMapOf<String, Rect>() }
    val thumbBitmaps = remember { mutableStateMapOf<String, ImageBitmap>() }
    val dropTargets = remember(blocks, draggingImageId) {
        draggingImageId?.let { NoteBlockDocument.buildImageDropTargets(blocks, it) }.orEmpty()
    }
    val slotYInFlow = remember { mutableStateOf<Map<ImageDropTarget, Float>>(emptyMap()) }
    val textLayouts = remember { mutableStateOf<Map<String, TextLayoutResult>>(emptyMap()) }
    var dragFingerInFlow by remember { mutableStateOf(Offset.Zero) }
    var dragStartFingerYInWindow by remember { mutableFloatStateOf(0f) }
    var dragMovedEnough by remember { mutableStateOf(false) }
    var snapDropLine by remember { mutableStateOf(true) }
    var lastAnimatedDropY by remember { mutableFloatStateOf(0f) }
    var isResizingImage by remember { mutableStateOf(false) }
    var lastHapticTarget by remember { mutableStateOf<ImageDropTarget?>(null) }
    val animatedDropLine by animateFloatAsState(
        dropLineYInFlow,
        animationSpec = if (snapDropLine || dropLineYInFlow == 0f || lastAnimatedDropY == 0f) {
            snap<Float>()
        } else {
            spring(stiffness = Spring.StiffnessMediumLow, dampingRatio = Spring.DampingRatioNoBouncy)
        },
        label = "dropLine",
    )
    LaunchedEffect(dropLineYInFlow) {
        if (dropLineYInFlow != 0f) {
            if (snapDropLine) snapDropLine = false
            lastAnimatedDropY = dropLineYInFlow
        }
    }
    val gap6Px = with(density) { 6.dp.toPx() }
    val minSlotLineYPx = with(density) { 2.dp.toPx() }
    val dragRevealThresholdPx = with(density) { 12.dp.toPx() }
    val liftPx = with(density) { 12.dp.toPx() }
    val chromePadPx = with(density) { 4.dp.toPx() }
    val view = LocalView.current
    val safeInsetPx = with(density) { 12.dp.toPx() }
    val toolbarReservePx = with(density) { 52.dp.toPx() }
    val toolbarHeightPx = with(density) { 38.dp.toPx() }
    val toolbarGapPx = with(density) { 8.dp.toPx() }

    val selectedAttachmentId = imageSelection?.let { sel ->
        NoteAttachmentMarkdown.inlineReferences(sel.source).singleOrNull()?.id
    }
    val selectedImageId = selectedAttachmentId?.let { aid ->
        NoteBlockDocument.imageBlockIdForAttachment(blocks, aid)
            ?: NoteBlockDocument.imageBlockIdAtOffset(document.markdown, imageSelection.start)
    }

    LaunchedEffect(draggingImageId) {
        onImageDragActive(draggingImageId != null)
        if (draggingImageId == null) lastHapticTarget = null
    }

    fun recordBoundsInFlow(blockId: String, coords: LayoutCoordinates) {
        val flow = flowCoords ?: return
        val topLeft = flow.localPositionOf(coords, Offset.Zero)
        val size = coords.size
        blockBoundsInFlow[blockId] = Rect(
            topLeft.x,
            topLeft.y,
            topLeft.x + size.width,
            topLeft.y + size.height,
        )
    }

    fun firstVisibleBlockBounds(): Rect? {
        for (block in blocks) {
            when (block) {
                is NoteDocBlock.TextBlock -> {
                    if (block.text.isEmpty()) continue
                    blockBoundsInFlow[block.id]?.let { return it }
                }
                is NoteDocBlock.ImageBlock -> blockBoundsInFlow[block.id]?.let { return it }
            }
        }
        return blocks.firstOrNull()?.id?.let { blockBoundsInFlow[it] }
    }

    fun recomputeSlotPositions() {
        val mapping = mutableMapOf<ImageDropTarget, Float>()
        val blockRects = blocks.map { blockBoundsInFlow[it.id] }
        if (blockRects.any { it == null }) return
        val rects = blockRects.filterNotNull()
        val firstContentTop = firstVisibleBlockBounds()?.top ?: rects.first().top
        dropTargets.filterIsInstance<ImageDropTarget.AtBlockIndex>().forEach { target ->
            val y = when {
                target.insertAt <= 0 ->
                    ImageBlockFlowAnchor.blockStartDropLineY(firstContentTop, gap6Px, minSlotLineYPx)
                target.insertAt >= blocks.size ->
                    ImageBlockFlowAnchor.blockEndDropLineY(rects.last().bottom, gap6Px)
                else -> ImageBlockFlowAnchor.blockGapDropLineY(
                    rects[target.insertAt - 1].bottom,
                    rects[target.insertAt].top,
                )
            }
            mapping[target] = y
        }
        dropTargets.filterIsInstance<ImageDropTarget.InText>().forEach { target ->
            val slot = target.slot
            val textBlock = blocks.filterIsInstance<NoteDocBlock.TextBlock>().firstOrNull { it.id == slot.textBlockId }
                ?: return@forEach
            val layout = textLayouts.value[slot.textBlockId] ?: return@forEach
            val rect = blockBoundsInFlow[slot.textBlockId] ?: return@forEach
            mapping[target] = dropSlotYInFlow(slot, textBlock.text, layout, rect.top, gap6Px, minSlotLineYPx)
        }
        slotYInFlow.value = mapping
    }

    fun pickDropTarget(fingerYInFlow: Float): Pair<ImageDropTarget, Float>? {
        recomputeSlotPositions()
        val mapping = slotYInFlow.value
        if (mapping.isEmpty()) return null
        val dragging = draggingImageId ?: return null
        val firstRect = firstVisibleBlockBounds()
        if (firstRect != null) {
            val firstMid = firstRect.top + firstRect.height / 2f
            if (fingerYInFlow <= firstMid) {
                val head = ImageDropTarget.AtBlockIndex(0)
                if (!NoteBlockDocument.isDropTargetNoOp(blocks, dragging, head)) {
                    mapping[head]?.let { return head to it }
                }
            }
        }
        val eligible = mapping.filterKeys { !NoteBlockDocument.isDropTargetNoOp(blocks, dragging, it) }
        if (eligible.isEmpty()) return null
        val best = eligible.minByOrNull { abs(it.value - fingerYInFlow) } ?: return null
        return best.key to best.value
    }

    LaunchedEffect(draggingImageId, dropTargets, textLayouts.value, blockBoundsInFlow.size, blocks) {
        if (draggingImageId == null) return@LaunchedEffect
        recomputeSlotPositions()
    }

    LaunchedEffect(dropTarget, draggingImageId) {
        val id = draggingImageId ?: return@LaunchedEffect
        val target = dropTarget ?: return@LaunchedEffect
        if (NoteBlockDocument.isDropTargetNoOp(blocks, id, target)) return@LaunchedEffect
        if (target != lastHapticTarget) {
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            lastHapticTarget = target
        }
    }

    fun selectImage(imageId: String) {
        val span = NoteBlockDocument.imageReferenceSpan(blocks, imageId) ?: return
        onImageSelection(ImageSpanSelection(span.first, span.second, document.revision))
    }

    fun commit(next: List<NoteDocBlock>, selection: TextRange = document.value.selection, reselectImageId: String? = null) {
        blocks = next
        val text = NoteBlockDocument.serialize(next)
        if (text != document.markdown) {
            val end = selection.end.coerceIn(0, text.length)
            document.edit(TextFieldValue(text, TextRange(end, end)))
        }
        reselectImageId?.let { selectImage(it) }
    }

    Box(modifier.fillMaxWidth().padding(horizontal = EditorHorizontalPaddingDp.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(top = 12.dp, bottom = 80.dp)
                .onGloballyPositioned {
                    flowCoords = it
                    if (draggingImageId != null) recomputeSlotPositions()
                },
        ) {
            blocks.forEach { block ->
                when (block) {
                    is NoteDocBlock.TextBlock -> {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { recordBoundsInFlow(block.id, it) },
                        ) {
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
                                        if (draggingImageId != null) recomputeSlotPositions()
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
                                        },
                                )
                            } else {
                                BasicText(
                                    text = block.text,
                                    style = style.copy(color = colors.onBackground),
                                    onTextLayout = { layout ->
                                        textLayouts.value = textLayouts.value + (block.id to layout)
                                        if (draggingImageId != null) recomputeSlotPositions()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .pointerInput(block.id) {
                                            detectTapGestures {
                                                onImageSelection(null)
                                                onEditAt(null)
                                            }
                                        },
                                )
                            }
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
                                .onGloballyPositioned { recordBoundsInFlow(block.id, it) },
                        ) {
                            NoteDocImageBlock(
                                flowCoords = flowCoords,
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
                                    focusManager.clearFocus(force = true)
                                    keyboard?.hide()
                                    selectImage(block.id)
                                },
                                onOpenGallery = {
                                    focusManager.clearFocus(force = true)
                                    keyboard?.hide()
                                    val index = attachments.filter { it.mime.startsWith("image/") }
                                        .indexOfFirst { it.id == block.attachmentId }.coerceAtLeast(0)
                                    onOpenGallery(index)
                                },
                                onDragStart = { fingerInFlow ->
                                    focusManager.clearFocus(force = true)
                                    keyboard?.hide()
                                    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                                    val startRootY = flowCoords?.localToRoot(fingerInFlow)?.y
                                        ?: (fingerInFlow.y + (flowCoords?.positionInRoot()?.y ?: 0f))
                                    draggingImageId = block.id
                                    dragFingerInFlow = fingerInFlow
                                    dragStartFingerYInWindow = startRootY
                                    dragMovedEnough = false
                                    snapDropLine = true
                                    lastAnimatedDropY = 0f
                                    dropTarget = null
                                    dropLineYInFlow = 0f
                                    selectImage(block.id)
                                },
                                onDragMove = { fingerInFlow ->
                                    dragFingerInFlow = fingerInFlow
                                    val fingerRootY = flowCoords?.localToRoot(fingerInFlow)?.y
                                        ?: (fingerInFlow.y + (flowCoords?.positionInRoot()?.y ?: 0f))
                                    val deltaY = abs(fingerRootY - dragStartFingerYInWindow)
                                    if (!dragMovedEnough && deltaY >= dragRevealThresholdPx) {
                                        dragMovedEnough = true
                                    }
                                    if (dragMovedEnough) {
                                        pickDropTarget(fingerInFlow.y)?.let { (target, y) ->
                                            dropTarget = target
                                            dropLineYInFlow = y
                                        }
                                    }
                                    onDragEdgeScroll(fingerRootY)
                                },
                                onDragEnd = { committed ->
                                    val dragging = draggingImageId
                                    if (committed && dragging != null && dragMovedEnough) {
                                        val target = dropTarget
                                        if (target != null) {
                                            NoteBlockDocument.moveImageToDropTarget(blocks, dragging, target)
                                                ?.let { commit(it, reselectImageId = dragging) }
                                        }
                                    } else if (committed && dragging != null) {
                                        selectImage(dragging)
                                    }
                                    draggingImageId = null
                                    dropTarget = null
                                    dropLineYInFlow = 0f
                                    dragMovedEnough = false
                                    snapDropLine = true
                                    lastAnimatedDropY = 0f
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
        val showIndicator = draggingImageId != null && dragMovedEnough && dropTarget != null &&
            draggingImageId?.let { NoteBlockDocument.isDropTargetNoOp(blocks, it, dropTarget!!) } == false

        DisposableEffect(
            overlaySelected,
            draggingImageId,
            isResizingImage,
            imageSelection,
            blockBoundsInFlow.size,
            editorViewportInWindow,
            measuredToolbarWidthPx,
            topChromeBottomInWindow,
            bottomChromeTopInWindow,
        ) {
            val image = overlaySelected
            val flow = flowCoords
            if (
                image != null && draggingImageId == null && !isResizingImage &&
                imageSelection != null && flow != null && topChromeBottomInWindow > 0f
            ) {
                val bounds = blockBoundsInFlow[image.id]
                if (bounds != null) {
                    val topLeft = flow.localToWindow(Offset(bounds.left, bounds.top))
                    val bottomRight = flow.localToWindow(Offset(bounds.right, bounds.bottom))
                    val windowRect = Rect(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y)
                    val placement = ImageBlockFlowAnchor.capsuleWindowPlacement(
                        imageWindow = windowRect,
                        toolbarWidthPx = measuredToolbarWidthPx,
                        toolbarHeightPx = toolbarHeightPx,
                        topChromeBottomInWindow = topChromeBottomInWindow,
                        bottomChromeTopInWindow = bottomChromeTopInWindow,
                        flowWidthPx = flowWidthPx,
                        edgePaddingPx = safeInsetPx,
                        gapPx = toolbarGapPx,
                        chromePaddingPx = chromePadPx,
                    )
                    onImageToolbarOverlay(
                        ImageBlockToolbarOverlay(
                            imageId = image.id,
                            placement = placement,
                            activeAlignment = image.alignment,
                            onAlign = { align ->
                                NoteBlockDocument.withImageAlignment(blocks, image.id, align)?.let { commit(it) }
                            },
                            onDelete = { onDetachImage(image.id) },
                        ),
                    )
                } else {
                    onImageToolbarOverlay(null)
                }
            } else {
                onImageToolbarOverlay(null)
            }
            onDispose { onImageToolbarOverlay(null) }
        }

        val flowTopInParent = flowCoords?.positionInParent()?.y ?: 0f
        if (showIndicator) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer { translationY = flowTopInParent + animatedDropLine }
                    .zIndex(15f)
                    .padding(horizontal = 4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(7.dp)
                            .border(BorderStroke(1.5.dp, colors.background), CircleShape)
                            .background(colors.primary, CircleShape),
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(2.5.dp)
                            .background(colors.primary),
                    )
                    Box(
                        Modifier
                            .size(7.dp)
                            .border(BorderStroke(1.5.dp, colors.background), CircleShape)
                            .background(colors.primary, CircleShape),
                    )
                }
            }
        }

        draggingImageId?.let { draggingId ->
            val thumb = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().firstOrNull { it.id == draggingId }
            val bmp = thumbBitmaps[draggingId]
            if (thumb != null) {
                val maxEdge = with(density) { 112.dp.toPx() }
                val aspect = bmp?.let { it.width.toFloat() / it.height.coerceAtLeast(1) } ?: (4f / 3f)
                val (thumbW, thumbH) = if (aspect >= 1f) {
                    maxEdge to (maxEdge / aspect)
                } else {
                    (maxEdge * aspect) to maxEdge
                }
                val clampedY = dragFingerInFlow.y.coerceIn(-maxEdge, flowCoords?.size?.height?.toFloat() ?: 10_000f)
                val fingerForThumb = Offset(dragFingerInFlow.x, clampedY)
                val thumbShape = RoundedCornerShape(10.dp)
                Box(
                    Modifier
                        .fillMaxSize()
                        .zIndex(30f)
                        .graphicsLayer {
                            translationX = fingerForThumb.x - thumbW / 2f
                            translationY = fingerForThumb.y - thumbH / 2f - liftPx
                            rotationZ = 1.5f
                            alpha = 0.92f
                        },
                ) {
                    if (bmp != null) {
                        Image(
                            bmp,
                            thumb.alt,
                            Modifier
                                .width(with(density) { thumbW.toDp() })
                                .height(with(density) { thumbH.toDp() })
                                .shadow(12.dp, thumbShape)
                                .border(BorderStroke(1.5.dp, MaterialTheme.colorScheme.surface.copy(alpha = 0.95f)), thumbShape)
                                .clip(thumbShape),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
            }
        }
    }
}

private fun dropSlotYInFlow(
    slot: ParagraphDropSlot,
    text: String,
    layout: TextLayoutResult,
    blockTopInFlow: Float,
    gapBeforePx: Float,
    minYInFlow: Float,
): Float {
    val safeLen = layout.layoutInput.text.length.coerceAtLeast(1)
    val paragraphs = NoteBlockDocument.splitParagraphs(text)
    return when (slot.afterParagraphIndex) {
        -1 -> ImageBlockFlowAnchor.blockStartDropLineY(blockTopInFlow, gapBeforePx, minYInFlow)
        paragraphs.lastIndex -> ImageBlockFlowAnchor.blockEndDropLineY(
            blockTopInFlow + layout.size.height,
            gapBeforePx,
        )
        else -> {
            val offsets = NoteBlockDocument.paragraphInsertOffsets(text)
            val charOff = offsets.getOrElse(slot.afterParagraphIndex) { text.length }
                .coerceIn(0, (safeLen - 1).coerceAtLeast(0))
            val line = layout.getLineForOffset(charOff)
            val bottom = blockTopInFlow + layout.getLineBottom(line)
            val nextChar = offsets.getOrElse(slot.afterParagraphIndex + 1) { text.length }.coerceIn(0, safeLen - 1)
            val nextTop = blockTopInFlow + layout.getLineTop(layout.getLineForOffset(nextChar))
            (bottom + nextTop) / 2f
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
    val isDark = androidx.compose.foundation.isSystemInDarkTheme()

    val handleCore = if (isDark) Color(0xFFF2EDE4) else Color(0xFF1C1C1E)
    val handleHalo = if (isDark) Color(0xFF2A2A2C) else Color.White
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
    } else Modifier

    val imageFrameModifier = Modifier.size(boxWidth, boxHeight)
    Box(modifier.fillMaxWidth(), contentAlignment = align) {
        Box(
            imageFrameModifier
                .onGloballyPositioned { imageBoxCoords = it }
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