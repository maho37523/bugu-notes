package com.dspro.android.ui.notes

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.zIndex
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
import com.dspro.android.data.notes.AttachmentAlignment
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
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
import kotlin.math.roundToInt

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
    onEnsureEditable: () -> Unit = {},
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
    val slots = remember(blocks, draggingImageId) {
        draggingImageId?.let { NoteBlockDocument.buildParagraphDropSlots(blocks, it) }.orEmpty()
    }
    val slotCenters = remember { mutableStateOf<Map<ParagraphDropSlot, Float>>(emptyMap()) }
    val textLayouts = remember { mutableStateOf<Map<String, TextLayoutResult>>(emptyMap()) }
    val textBlockTops = remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var dragFingerY by remember { mutableFloatStateOf(0f) }
    var isResizingImage by remember { mutableStateOf(false) }
    val animatedDropLine by animateFloatAsState(dropLineY, label = "dropLine")
    val view = LocalView.current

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
                    } else {
                        if (block.text.isNotEmpty()) {
                            Text(
                                block.text,
                                style = style,
                                color = colors.onBackground,
                                modifier = Modifier.pointerInput(block.id) {
                                    detectTapGestures { onEditAt(null) }
                                },
                            )
                        }
                    }
                }
                is NoteDocBlock.ImageBlock -> {
                    val row = attachmentsById[block.attachmentId]
                    val selected = imageSelection?.let {
                        NoteBlockDocument.imageBlockIdAtOffset(document.markdown, it.start) == block.id
                    } == true
                    val ghost = draggingImageId == block.id
                    var resizingThis by remember(block.id) { mutableStateOf(false) }
                    Column(Modifier.fillMaxWidth()) {
                        if (selected && !ghost && !resizingThis) {
                            Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                                NoteImageBlockCapsuleToolbar(
                                    activeAlignment = block.alignment,
                                    onAlign = { align ->
                                        NoteBlockDocument.withImageAlignment(blocks, block.id, align)?.let { commit(it) }
                                    },
                                    onDelete = { onDetachImage(block.id) },
                                )
                            }
                        }
                        NoteDocImageBlock(
                        block = block,
                        row = row,
                        files = files,
                        document = document,
                        containerWidthPx = containerWidthPx,
                        selected = selected && !ghost,
                        ghost = ghost,
                        isEditing = isEditing,
                        modifier = Modifier.fillMaxWidth(),
                        reorderEnabled = draggingImageId == null && !isResizingImage && !resizingThis,
                        onResizingChanged = { resizing ->
                            resizingThis = resizing
                            isResizingImage = resizing
                        },
                        onPersistWidth = { percent ->
                            NoteBlockDocument.withImageWidthFraction(blocks, block.id, ImageLayoutMath.widthPercentToFraction(percent))
                                ?.let { commit(it) }
                        },
                        onEnsureEditable = onEnsureEditable,
                        onSelect = {
                            onEnsureEditable()
                            focusManager.clearFocus()
                            keyboard?.hide()
                            selectImage(block.id)
                        },
                        onOpenGallery = {
                            val index = attachments.filter { it.mime.startsWith("image/") }
                                .indexOfFirst { it.id == block.attachmentId }.coerceAtLeast(0)
                            onOpenGallery(index)
                        },
                        onDragStart = {
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            draggingImageId = block.id
                            selectImage(block.id)
                        },
                        onDragMove = { fingerY ->
                            dragFingerY = fingerY
                            val nearest = slotCenters.value.minByOrNull { abs(it.value - fingerY) }
                            if (nearest != null) {
                                dropSlot = nearest.key
                                dropLineY = nearest.value
                            }
                            onDragEdgeScroll(fingerY)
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
                    )
                    }
                }
            }
        }
        }
        draggingImageId?.let { draggingId ->
            val thumb = blocks.filterIsInstance<NoteDocBlock.ImageBlock>().firstOrNull { it.id == draggingId }
            if (thumb != null) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .offset { androidx.compose.ui.unit.IntOffset(0, (dragFingerY - flowTopY - with(density) { 56.dp.roundToPx() }).roundToInt()) }
                        .zIndex(10f),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(with(density) { (containerWidthPx * thumb.clampedWidthFraction()).toDp() }, 64.dp)
                            .graphicsLayer(scaleX = 0.94f, scaleY = 0.94f, alpha = 0.92f)
                            .shadow(12.dp, MaterialTheme.shapes.medium)
                            .background(colors.surfaceContainerHigh, MaterialTheme.shapes.medium),
                    )
                }
            }
        }
        if (draggingImageId != null && animatedDropLine > 0f) {
            val lineY = (animatedDropLine - flowTopY).roundToInt()
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(2.dp)
                    .offset { androidx.compose.ui.unit.IntOffset(0, lineY) }
                    .padding(horizontal = 12.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(colors.primary, RoundedCornerShape(4.dp)),
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .height(3.dp)
                            .background(colors.primary.copy(alpha = 0.9f)),
                    )
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(colors.primary, RoundedCornerShape(4.dp)),
                    )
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
    isEditing: Boolean,
    reorderEnabled: Boolean,
    modifier: Modifier = Modifier,
    onPersistWidth: (widthPercent: Int) -> Unit,
    onSelect: () -> Unit,
    onOpenGallery: () -> Unit,
    onEnsureEditable: () -> Unit,
    onResizingChanged: (Boolean) -> Unit,
    onDragStart: () -> Unit,
    onDragMove: (Float) -> Unit,
    onDragEnd: (committed: Boolean) -> Unit,
) {
    val density = LocalDensity.current
    val container = containerWidthPx.toFloat().coerceAtLeast(1f)
    val maxPreviewHeightPx = with(density) { 560.dp.toPx() }
    val path = row?.let { files?.file(it)?.path }
    val probe = remember(path) {
        path?.let { runCatching { LongImageTilePlanner.probeFile(it) }.getOrNull() }
    }
    var previewFraction by remember(block.id) { mutableFloatStateOf(block.clampedWidthFraction()) }
    LaunchedEffect(block.widthFraction, block.alignment, document.revision) {
        previewFraction = block.clampedWidthFraction()
    }
    val layoutActive = selected && !ghost
    val fraction = if (layoutActive) previewFraction else block.clampedWidthFraction()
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
        onPersistWidth(ImageLayoutMath.fractionToWidthPercent(previewFraction))
    }
    val tiled = probe?.let {
        it.isLongImage && (it.logical.height.toFloat() / it.logical.width.coerceAtLeast(1) > 2.8f || it.logical.height > 3000)
    } == true
    val alpha = if (ghost) 0.25f else 1f
    val scaleModifier = Modifier
    val placeholderBorder = if (ghost) {
        Modifier.border(
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            MaterialTheme.shapes.medium,
        )
    } else Modifier
    var boxTopInRoot by remember { mutableFloatStateOf(0f) }

    val handleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.62f)
    val handleStroke = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f)
    fun Modifier.stableResizeHandle(): Modifier = pointerInput(block.id, "resize") {
        var startWidthPx = 0f
        var cumulativeX = 0f
        detectDragGestures(
            onDragStart = {
                onResizingChanged(true)
                startWidthPx = ImageLayoutMath.imageWidthPx(container, previewFraction)
                cumulativeX = 0f
            },
            onDrag = { change, dragAmount ->
                change.consume()
                cumulativeX += dragAmount.x
                previewFraction = ImageLayoutMath.widthFractionFromStartPx(container, startWidthPx, cumulativeX)
            },
            onDragEnd = {
                onResizingChanged(false)
                persistWidth()
            },
            onDragCancel = {
                onResizingChanged(false)
            },
        )
    }

    Box(modifier.fillMaxWidth(), contentAlignment = align) {
        Box(
            Modifier
                .size(boxWidth, boxHeight)
                .alpha(alpha)
                .then(scaleModifier)
                .then(placeholderBorder)
                .then(
                    if (selected && !ghost) {
                        Modifier
                            .border(
                                BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)),
                                MaterialTheme.shapes.medium,
                            )
                            .clip(MaterialTheme.shapes.medium)
                    } else Modifier
                )
                .onGloballyPositioned { boxTopInRoot = it.positionInRoot().y }
                .pointerInput(block.id, "tap") {
                    detectTapGestures(
                        onTap = {
                            if (!selected) {
                                onEnsureEditable()
                                onSelect()
                            }
                        },
                        onDoubleTap = { onOpenGallery() },
                    )
                }
                .then(
                    if (reorderEnabled && !ghost) {
                        Modifier.pointerInput(block.id, "reorder") {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { onDragStart() },
                                onDrag = { change, _ ->
                                    change.consume()
                                    onDragMove(boxTopInRoot + change.position.y)
                                },
                                onDragEnd = { onDragEnd(true) },
                                onDragCancel = { onDragEnd(false) },
                            )
                        }
                    } else Modifier,
                ),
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
            if (layoutActive) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .padding(end = 4.dp)
                        .zIndex(2f)
                        .size(width = 44.dp, height = 56.dp)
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