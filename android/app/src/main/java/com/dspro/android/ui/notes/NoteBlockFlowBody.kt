package com.dspro.android.ui.notes

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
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
import kotlinx.coroutines.launch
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

    Column(modifier.fillMaxWidth().padding(horizontal = EditorHorizontalPaddingDp.dp)) {
        blocks.forEach { block ->
            when (block) {
                is NoteDocBlock.TextBlock -> {
                    val showDropLine = dropSlot?.textBlockId == block.id
                    if (showDropLine && dropLineY > 0f) {
                        Box(
                            Modifier.fillMaxWidth().height(2.dp)
                                .background(colors.primary.copy(alpha = 0.7f)),
                        )
                    }
                    if (isEditing) {
                        BasicTextField(
                            value = block.text,
                            onValueChange = { nextText ->
                                val index = blocks.indexOfFirst { it.id == block.id }
                                if (index < 0) return@BasicTextField
                                val next = blocks.toMutableList()
                                next[index] = block.copy(text = nextText)
                                commit(next)
                            },
                            textStyle = style.copy(color = colors.onBackground),
                            cursorBrush = SolidColor(colors.primary),
                            modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp).onGloballyPositioned { coords ->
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
                        containerWidthPx = containerWidthPx,
                        selected = selected && !ghost,
                        ghost = ghost,
                        isEditing = isEditing,
                        modifier = Modifier.fillMaxWidth(),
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
}

@Composable
private fun NoteDocImageBlock(
    block: NoteDocBlock.ImageBlock,
    row: AttachmentEntity?,
    files: NoteAttachmentFiles?,
    containerWidthPx: Int,
    selected: Boolean,
    ghost: Boolean,
    isEditing: Boolean,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit,
    onOpenGallery: () -> Unit,
    onDragStart: () -> Unit,
    onDragMove: (Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    val density = LocalDensity.current
    val path = row?.let { files?.file(it)?.path }
    val probe = remember(path) {
        path?.let { runCatching { LongImageTilePlanner.probeFile(it) }.getOrNull() }
    }
    val fraction = block.clampedWidthFraction()
    val bias = block.clampedBias()
    val imageWidthPx = ImageLayoutMath.imageWidthPx(containerWidthPx.toFloat(), fraction)
    val boxWidth = with(density) { imageWidthPx.roundToInt().toDp() }
    val align = when {
        fraction >= 0.99f -> Alignment.Center
        bias >= 0.67f -> Alignment.CenterEnd
        bias <= 0.33f -> Alignment.CenterStart
        else -> Alignment.Center
    }
    val tiled = probe?.let {
        it.isLongImage && (it.logical.height.toFloat() / it.logical.width.coerceAtLeast(1) > 2.8f || it.logical.height > 3000)
    } == true
    val alpha = if (ghost) 0.35f else 1f
    val borderModifier = if (selected) {
        Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), MaterialTheme.shapes.medium)
    } else Modifier

    var rootY by remember { mutableFloatStateOf(0f) }
    Box(modifier.fillMaxWidth(), contentAlignment = align) {
        Column(
            Modifier
                .width(boxWidth)
                .alpha(alpha)
                .then(borderModifier)
                .onGloballyPositioned { rootY = it.positionInRoot().y }
                .pointerInput(block.id) {
                    detectTapGestures(
                        onTap = { onSelect() },
                        onDoubleTap = { onOpenGallery() },
                    )
                }
                .then(
                    if (isEditing) {
                        Modifier.pointerInput(block.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { onDragStart() },
                                onDrag = { change, _ ->
                                    change.consume()
                                    onDragMove(rootY + change.position.y)
                                },
                                onDragEnd = { onDragEnd() },
                                onDragCancel = { onDragEnd() },
                            )
                        }
                    } else Modifier
                ),
        ) {
            when {
                path == null || probe == null || !probe.valid -> {
                    Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) {
                        Text(AttachmentImage.unavailableLabel(row == null, null), color = MaterialTheme.colorScheme.paperSecondaryText)
                    }
                }
                tiled -> {
                    val tiles = remember(probe, imageWidthPx) {
                        LongImageTilePlanner.fullscreenTiles(probe, imageWidthPx.roundToInt())
                    }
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
                            )
                        }
                    }
                }
                else -> {
                    val aspect = probe.logical.width.toFloat() / probe.logical.height.coerceAtLeast(1)
                    val heightDp = with(density) { (imageWidthPx / aspect).roundToInt().toDp() }
                    val bitmap by produceState<android.graphics.Bitmap?>(null, path) {
                        value = withContext(Dispatchers.IO) {
                            row?.let { r -> files?.let { f -> AttachmentImage.decodeBitmap(f, r, 1400).first } }
                        }
                    }
                    Box(Modifier.fillMaxWidth().height(heightDp.coerceAtLeast(48.dp)), contentAlignment = Alignment.TopCenter) {
                        if (bitmap == null) {
                            CircularProgressIndicator(Modifier.height(20.dp).width(20.dp))
                        } else {
                            Image(bitmap!!.asImageBitmap(), block.alt, Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}