package com.dspro.android.ui.notes

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.pointer.pointerInput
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
    imageToolbar: @Composable (ImageSpanSelection, Modifier) -> Unit = { _, _ -> },
    onOpenGallery: (Int) -> Unit = {},
    onDragEdgeScroll: (fingerY: Float) -> Unit = {},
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
    val view = LocalView.current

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
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 24.dp)
                                .onFocusChanged { state ->
                                    if (state.isFocused) {
                                        document.blockFlowCaret = block.id to field.selection.start
                                        onFocus(true)
                                    }
                                }
                                .onGloballyPositioned { coords ->
                                if (draggingImageId != null) {
                                    val top = coords.positionInRoot().y
                                    val bottom = top + coords.size.height
                                    val mapping = slotCenters.value.toMutableMap()
                                    slots.filter { it.textBlockId == block.id }.forEach { slot ->
                                        val fraction = (slot.afterParagraphIndex + 1).toFloat() /
                                            (NoteBlockDocument.splitParagraphs(block.text).size + 1).coerceAtLeast(1)
                                        mapping[slot] = top + (bottom - top) * fraction
                                    }
                                    slotCenters.value = mapping + slotCenters.value.filterKeys { it.textBlockId != block.id }
                                }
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
                        onPersistLayout = { percent, bias ->
                            val span = NoteBlockDocument.imageReferenceSpan(blocks, block.id) ?: return@NoteDocImageBlock
                            document.setImageLayout(span.first, span.second, percent, bias, document.revision)
                        },
                        onSelect = {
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
                            val nearest = slotCenters.value.minByOrNull { abs(it.value - fingerY) }
                            if (nearest != null) {
                                dropSlot = nearest.key
                                dropLineY = nearest.value
                            }
                            onDragEdgeScroll(fingerY)
                        },
                        onDragEnd = {
                            val target = dropSlot
                            val dragging = draggingImageId
                            if (dragging != null && target != null) {
                                NoteBlockDocument.moveImageToParagraphSlot(blocks, dragging, target)?.let { commit(it) }
                            }
                            draggingImageId = null
                            dropSlot = null
                        },
                    )
                    if (selected && isEditing && !ghost) {
                        imageToolbar(
                            requireNotNull(NoteBlockDocument.imageReferenceSpan(blocks, block.id)).let { (start, source) ->
                                ImageSpanSelection(start, source, document.revision)
                            },
                            Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 8.dp),
                        )
                    }
                }
            }
        }
        }
        if (draggingImageId != null && dropLineY > 0f) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .offset { androidx.compose.ui.unit.IntOffset(0, (dropLineY - flowTopY).roundToInt()) }
                    .background(colors.primary.copy(alpha = 0.85f)),
            )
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
    modifier: Modifier = Modifier,
    onPersistLayout: (widthPercent: Int, horizontalBias: Float?) -> Unit,
    onSelect: () -> Unit,
    onOpenGallery: () -> Unit,
    onDragStart: () -> Unit,
    onDragMove: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val density = LocalDensity.current
    val container = containerWidthPx.toFloat().coerceAtLeast(1f)
    val maxPreviewHeightPx = with(density) { 560.dp.toPx() }
    val path = row?.let { files?.file(it)?.path }
    val probe = remember(path) {
        path?.let { runCatching { LongImageTilePlanner.probeFile(it) }.getOrNull() }
    }
    var previewFraction by remember(block.id) { mutableFloatStateOf(block.clampedWidthFraction()) }
    var previewBias by remember(block.id) { mutableFloatStateOf(block.clampedBias()) }
    var previewPercent by remember(block.id) { mutableIntStateOf(ImageLayoutMath.fractionToWidthPercent(block.clampedWidthFraction())) }
    var showCapsule by remember(block.id) { mutableStateOf(false) }
    LaunchedEffect(block.widthFraction, block.horizontalBias, document.revision) {
        previewFraction = block.clampedWidthFraction()
        previewBias = block.clampedBias()
        previewPercent = ImageLayoutMath.fractionToWidthPercent(previewFraction)
    }
    val fraction = if (selected && isEditing) previewFraction else block.clampedWidthFraction()
    val bias = if (selected && isEditing) previewBias else block.clampedBias()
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
    fun persistLayout() {
        val layout = ImageLayoutMath.serializeLayout(previewFraction, previewBias)
        onPersistLayout(layout.widthPercent, layout.horizontalBias)
    }
    val tiled = probe?.let {
        it.isLongImage && (it.logical.height.toFloat() / it.logical.width.coerceAtLeast(1) > 2.8f || it.logical.height > 3000)
    } == true
    val alpha = if (ghost) 0.38f else 1f
  val scaleModifier = if (ghost) Modifier.graphicsLayer(scaleX = 0.96f, scaleY = 0.96f) else Modifier
    var rootY by remember { mutableFloatStateOf(0f) }

    val resizeGestures = Modifier.pointerInput(block.id, container, previewFraction) {
        detectDragGestures(
            onDragStart = { showCapsule = true },
            onDrag = { change, dragAmount ->
                change.consume()
                val resized = ImageLayoutMath.applyRightHandleDrag(
                    container,
                    previewFraction,
                    previewBias,
                    dragAmount.x,
                )
                previewFraction = resized.widthFraction
                previewBias = resized.horizontalBias
                previewPercent = ImageLayoutMath.fractionToWidthPercent(previewFraction)
            },
            onDragEnd = {
                showCapsule = false
                persistLayout()
            },
            onDragCancel = {
                showCapsule = false
                persistLayout()
            },
        )
    }

    Box(modifier.fillMaxWidth(), contentAlignment = align) {
        Box(
            Modifier
                .size(boxWidth, boxHeight)
                .alpha(alpha)
                .then(scaleModifier)
                .then(
                    if (selected) {
                        Modifier
                            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), MaterialTheme.shapes.medium)
                            .clip(MaterialTheme.shapes.medium)
                    } else Modifier
                )
                .onGloballyPositioned { rootY = it.positionInRoot().y + it.size.height / 2f }
                .pointerInput(block.id, selected) {
                    detectTapGestures(
                        onTap = {
                            if (selected) onOpenGallery() else onSelect()
                        },
                    )
                }
                .then(
                    if (selected && isEditing && !ghost && fraction < 0.99f) {
                        Modifier.pointerInput(block.id, container, previewFraction, previewBias) {
                            detectDragGestures(
                                onDrag = { change, dragAmount ->
                                    change.consume()
                                    val dragged = ImageLayoutMath.applyHorizontalDrag(
                                        container,
                                        previewFraction,
                                        previewBias,
                                        dragAmount.x,
                                    )
                                    previewBias = ImageLayoutMath.snapBias(dragged) ?: dragged
                                },
                                onDragEnd = { persistLayout() },
                                onDragCancel = { persistLayout() },
                            )
                        }
                    } else Modifier,
                )
                .then(
                    if (isEditing && !ghost) {
                        Modifier.pointerInput(block.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { onDragStart() },
                                onDrag = { change, _ ->
                                    change.consume()
                                    onDragMove(change.position.y + rootY)
                                },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() },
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
            if (selected && isEditing && !ghost) {
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .size(44.dp)
                        .then(resizeGestures),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .width(5.dp)
                            .height(28.dp)
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.8f),
                                RoundedCornerShape(3.dp),
                            ),
                    )
                }
                Box(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .size(44.dp)
                        .then(resizeGestures),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                                RoundedCornerShape(5.dp),
                            ),
                    )
                }
                if (showCapsule) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = 6.dp, end = 4.dp)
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
            }
        }
    }
}