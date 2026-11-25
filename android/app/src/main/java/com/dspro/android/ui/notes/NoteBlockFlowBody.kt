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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.codeBlockSurface
import com.dspro.android.ui.inlineCodeBg
import com.dspro.android.ui.inlineCodeFg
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
    contentScrollOffset: Int = 0,
) {
    val style = canonicalPaperBodyStyle(MaterialTheme.typography.bodyLarge)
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
    val imageBoundsInFlow = remember { mutableStateMapOf<String, Rect>() }
    val thumbBitmaps = remember { mutableStateMapOf<String, ImageBitmap>() }
    val dropTargets = remember(blocks, draggingImageId) {
        draggingImageId?.let { NoteBlockDocument.buildImageDropTargets(blocks, it) }.orEmpty()
    }
    val slotYInFlow = remember { mutableStateOf<Map<ImageDropTarget, Float>>(emptyMap()) }
    val textLayouts = remember { mutableStateOf<Map<String, TextLayoutResult>>(emptyMap()) }
    val readLineMetrics = remember { mutableStateMapOf<String, BlockReadLineMetrics>() }
    var pendingFocus by remember { mutableStateOf<Pair<String, Int>?>(null) }
    val overlaySettled = com.dspro.android.ui.LocalOverlayTransitionSettled.current; val c = Dsh.colors
    val bodyRenderer = remember(colors, c) {
        NoteLineRenderer(
            c.accent, codeBlockSurface(colors), inlineCodeBg(colors), inlineCodeFg(colors),
            colors.primary, colors.onSurfaceVariant, colors.onSurfaceVariant.copy(alpha = 0.48f),
        )
    }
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

    fun blockRect(blockId: String): Rect? = imageBoundsInFlow[blockId] ?: blockBoundsInFlow[blockId]

    fun firstVisibleBlockBounds(): Rect? {
        for (block in blocks) {
            when (block) {
                is NoteDocBlock.TextBlock -> {
                    if (block.text.isEmpty()) continue
                    blockRect(block.id)?.let { return it }
                }
                is NoteDocBlock.ImageBlock -> blockRect(block.id)?.let { return it }
            }
        }
        return blocks.firstOrNull()?.id?.let { blockRect(it) }
    }

    fun recomputeSlotPositions() {
        val mapping = mutableMapOf<ImageDropTarget, Float>()
        val blockRects = blocks.map { blockRect(it.id) }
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
            val rect = blockBoundsInFlow[slot.textBlockId] ?: return@forEach
            val layout = textLayouts.value[slot.textBlockId]
            val metrics = readLineMetrics[slot.textBlockId]
            mapping[target] = dropSlotYInFlow(slot, textBlock.text, layout, metrics, rect.top, gap6Px, minSlotLineYPx)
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

    LaunchedEffect(draggingImageId, dropTargets, textLayouts.value, readLineMetrics.size, blockBoundsInFlow.size, blocks) {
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

    fun globalOffset(blockId: String, local: Int): Int {
        var cursor = 0
        blocks.forEach { block ->
            when (block) {
                is NoteDocBlock.TextBlock -> {
                    if (block.id == blockId) return cursor + local
                    cursor += block.text.length
                }
                is NoteDocBlock.ImageBlock -> cursor += NoteBlockDocument.serialize(listOf(block)).length
            }
        }
        return cursor + local
    }

    fun focusTextBlock(blockId: String, localOffset: Int) {
        onImageSelection(null)
        pendingFocus = blockId to localOffset
        onEditAt(globalOffset(blockId, localOffset))
    }

    fun globalSelection(blockId: String, local: TextRange): TextRange {
        val start = globalOffset(blockId, local.start)
        val end = globalOffset(blockId, local.end)
        return TextRange(start, end)
    }

    fun syncDocumentSelection(blockId: String, local: Int) {
        val next = TextRange(globalOffset(blockId, local))
        val current = document.value
        if (current.text == NoteBlockDocument.serialize(blocks) && current.selection != next) {
            document.edit(current.copy(selection = next))
        }
    }

    fun commit(
        next: List<NoteDocBlock>,
        caretBlockId: String? = null,
        caretLocal: TextRange? = null,
        reselectImageId: String? = null,
    ) {
        blocks = next
        val text = NoteBlockDocument.serialize(next)
        if (text != document.markdown) {
            val selection = when {
                caretBlockId != null && caretLocal != null -> globalSelection(caretBlockId, caretLocal)
                else -> document.value.selection
            }
            val safeStart = selection.start.coerceIn(0, text.length)
            val safeEnd = selection.end.coerceIn(0, text.length)
            document.edit(TextFieldValue(text, TextRange(safeStart, safeEnd)))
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
                        val blockIndex = blocks.indexOfFirst { it.id == block.id }
                        val isLastBlock = blockIndex == blocks.lastIndex
                        val isEmpty = block.text.isEmpty()
                        val readMin = when {
                            isEmpty && isLastBlock -> 48.dp
                            isEmpty -> 8.dp
                            else -> 0.dp
                        }
                        val editMin = when {
                            isEmpty && isLastBlock -> 56.dp
                            isEmpty -> 24.dp
                            else -> 24.dp
                        }
                        val textStyle = style.copy(color = colors.onBackground)
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .onGloballyPositioned { recordBoundsInFlow(block.id, it) },
                        ) {
                            if (isEditing) {
                                var field by remember(block.id) {
                                    mutableStateOf(TextFieldValue(block.text, TextRange(block.text.length)))
                                }
                                val focusRequester = remember(block.id) { FocusRequester() }
                                var fieldFocused by remember(block.id) { mutableStateOf(false) }
                                val caret = if (fieldFocused) field.selection.min else -1
                                val lineStart = if (fieldFocused) {
                                    block.text.lastIndexOf('\n', field.selection.min - 1) + 1
                                } else -1
                                val useFenceHybrid = MarkdownSyntaxCore.hasFencedCodeBlocks(block.text)
                                val rendered = remember(block.text, lineStart, caret) {
                                    wrapLongAsciiRuns(
                                        bodyRenderer.render(block.text, lineStart, caret),
                                        block.text,
                                    )
                                }
                                val transformation = remember(rendered) { VisualTransformation { rendered } }
                                LaunchedEffect(block.text, document.revision, document.value.selection) {
                                    if (field.text != block.text) field = field.copy(text = block.text)
                                    if (!fieldFocused) return@LaunchedEffect
                                    val blockStart = globalOffset(block.id, 0)
                                    val caret = document.value.selection
                                    if (caret.min in blockStart..(blockStart + block.text.length)) {
                                        val local = (caret.min - blockStart).coerceIn(0, field.text.length)
                                        val localRange = TextRange(local, (caret.max - blockStart).coerceIn(0, field.text.length))
                                        if (field.selection != localRange) field = field.copy(selection = localRange)
                                    }
                                }
                                LaunchedEffect(pendingFocus, isEditing) {
                                    val pending = pendingFocus ?: return@LaunchedEffect
                                    if (pending.first != block.id) return@LaunchedEffect
                                    val safe = pending.second.coerceIn(0, field.text.length)
                                    field = field.copy(selection = TextRange(safe, safe))
                                    if (!useFenceHybrid) focusRequester.requestFocus()
                                    document.blockFlowCaret = block.id to safe
                                    pendingFocus = null
                                }
                                LaunchedEffect(overlaySettled, focusBody, block.id, useFenceHybrid) {
                                    if (overlaySettled && focusBody && isLastBlock && !useFenceHybrid) {
                                        focusRequester.requestFocus()
                                        onFocusApplied()
                                    }
                                }
                                if (useFenceHybrid) {
                                    FenceHybridNoteBody(
                                        value = field,
                                        onValueChange = { next ->
                                            syncDocumentSelection(block.id, next.selection.start)
                                            field = field.copy(selection = next.selection, composition = next.composition)
                                            document.blockFlowCaret = block.id to next.selection.start
                                        },
                                        onEdit = { next ->
                                            val edited = if (field.text == next.text) {
                                                syncDocumentSelection(block.id, next.selection.start)
                                                next
                                            } else automaticEdit(field, next)
                                            field = edited
                                            document.blockFlowCaret = block.id to edited.selection.start
                                            val index = blocks.indexOfFirst { it.id == block.id }
                                            if (index < 0) return@FenceHybridNoteBody
                                            val nextBlocks = blocks.toMutableList()
                                            nextBlocks[index] = block.copy(text = edited.text)
                                            commit(nextBlocks, block.id, edited.selection)
                                        },
                                        renderer = bodyRenderer,
                                        style = textStyle,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = editMin),
                                        focusBody = focusBody && isLastBlock,
                                        onFocusApplied = onFocusApplied,
                                        onFocus = { state ->
                                            fieldFocused = state
                                            if (state) {
                                                onImageSelection(null)
                                                document.blockFlowCaret = block.id to field.selection.start
                                                syncDocumentSelection(block.id, field.selection.start)
                                                onFocus(true)
                                            } else onFocus(false)
                                        },
                                        onToggleTask = { lineStart ->
                                            onImageSelection(null)
                                            MarkdownSyntaxCore.toggleTaskAtOffset(block.text, lineStart)?.let { updated ->
                                                val index = blocks.indexOfFirst { it.id == block.id }
                                                if (index < 0) return@let
                                                val nextBlocks = blocks.toMutableList()
                                                nextBlocks[index] = block.copy(text = updated)
                                                commit(nextBlocks)
                                            }
                                        },
                                        overlaySettled = overlaySettled,
                                        focusRequester = focusRequester,
                                    )
                                } else BasicTextField(
                                    value = field,
                                    onValueChange = { next ->
                                        val edited = if (field.text == next.text) {
                                            syncDocumentSelection(block.id, next.selection.start)
                                            next
                                        } else automaticEdit(field, next)
                                        field = edited
                                        document.blockFlowCaret = block.id to edited.selection.start
                                        val index = blocks.indexOfFirst { it.id == block.id }
                                        if (index < 0) return@BasicTextField
                                        val nextBlocks = blocks.toMutableList()
                                        nextBlocks[index] = block.copy(text = edited.text)
                                        commit(nextBlocks, block.id, edited.selection)
                                    },
                                    textStyle = textStyle,
                                    cursorBrush = SolidColor(colors.primary),
                                    visualTransformation = transformation,
                                    onTextLayout = { layout ->
                                        textLayouts.value = textLayouts.value + (block.id to layout)
                                        if (draggingImageId != null) recomputeSlotPositions()
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = editMin)
                                        .focusRequester(focusRequester)
                                        .onFocusChanged { state ->
                                            fieldFocused = state.isFocused
                                            if (state.isFocused) {
                                                onImageSelection(null)
                                                document.blockFlowCaret = block.id to field.selection.start
                                                syncDocumentSelection(block.id, field.selection.start)
                                                onFocus(true)
                                            } else {
                                                onFocus(false)
                                            }
                                        },
                                )
                            } else if (isEmpty) {
                                Box(
                                    Modifier
                                        .fillMaxWidth()
                                        .heightIn(min = readMin)
                                        .pointerInput(block.id, isLastBlock) {
                                            detectTapGestures {
                                                focusTextBlock(block.id, if (isLastBlock) 0 else block.text.length)
                                            }
                                        },
                                )
                            } else {
                                PaperMarkdownReadView(
                                    block.text,
                                    Modifier.fillMaxWidth(),
                                    onEditAt = { local -> focusTextBlock(block.id, local) },
                                    onToggleTask = { lineStart ->
                                        onImageSelection(null)
                                        MarkdownSyntaxCore.toggleTaskAtOffset(block.text, lineStart)?.let { updated ->
                                            val index = blocks.indexOfFirst { it.id == block.id }
                                            if (index < 0) return@let
                                            val nextBlocks = blocks.toMutableList()
                                            nextBlocks[index] = block.copy(text = updated)
                                            commit(nextBlocks)
                                        }
                                    },
                                    onLineMetrics = { metrics ->
                                        readLineMetrics[block.id] = metrics
                                        if (draggingImageId != null) recomputeSlotPositions()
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
                        Box(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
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
                                onImageFramePositioned = { coords ->
                                    val flow = flowCoords ?: return@NoteDocImageBlock
                                    val topLeft = flow.localPositionOf(coords, Offset.Zero)
                                    val size = coords.size
                                    imageBoundsInFlow[block.id] = Rect(
                                        topLeft.x,
                                        topLeft.y,
                                        topLeft.x + size.width,
                                        topLeft.y + size.height,
                                    )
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
            imageBoundsInFlow.size,
            editorViewportInWindow,
            measuredToolbarWidthPx,
            topChromeBottomInWindow,
            bottomChromeTopInWindow,
            contentScrollOffset,
        ) {
            val image = overlaySelected
            val flow = flowCoords
            if (
                image != null && draggingImageId == null && !isResizingImage &&
                imageSelection != null && flow != null && topChromeBottomInWindow > 0f
            ) {
                val bounds = imageBoundsInFlow[image.id]
                if (bounds != null) {
                    val topLeft = flow.localToWindow(Offset(bounds.left, bounds.top))
                    val bottomRight = flow.localToWindow(Offset(bounds.right, bounds.bottom))
                    val windowRect = Rect(topLeft.x, topLeft.y, bottomRight.x, bottomRight.y)
                    val viewport = editorViewportInWindow
                    if (viewport != null && (windowRect.bottom < viewport.top || windowRect.top > viewport.bottom)) {
                        onImageToolbarOverlay(null)
                    } else {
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
                    }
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
    layout: TextLayoutResult?,
    metrics: BlockReadLineMetrics?,
    blockTopInFlow: Float,
    gapBeforePx: Float,
    minYInFlow: Float,
): Float {
    val paragraphs = NoteBlockDocument.splitParagraphs(text)
    val blockHeight = layout?.size?.height?.toFloat() ?: metrics?.heightPx ?: 0f
    fun offsetMid(charOff: Int, nextOff: Int): Float {
        val bottom = layout?.let {
            val safe = charOff.coerceIn(0, (it.layoutInput.text.length - 1).coerceAtLeast(0))
            blockTopInFlow + it.getLineBottom(it.getLineForOffset(safe))
        } ?: blockTopInFlow + (metrics?.lineBottomForOffset(charOff) ?: blockHeight)
        val nextTop = layout?.let {
            val safe = nextOff.coerceIn(0, (it.layoutInput.text.length - 1).coerceAtLeast(0))
            blockTopInFlow + it.getLineTop(it.getLineForOffset(safe))
        } ?: blockTopInFlow + (metrics?.lineTopForOffset(nextOff) ?: blockHeight)
        return (bottom + nextTop) / 2f
    }
    return when (slot.afterParagraphIndex) {
        -1 -> ImageBlockFlowAnchor.blockStartDropLineY(blockTopInFlow, gapBeforePx, minYInFlow)
        paragraphs.lastIndex -> ImageBlockFlowAnchor.blockEndDropLineY(blockTopInFlow + blockHeight, gapBeforePx)
        else -> {
            val offsets = NoteBlockDocument.paragraphInsertOffsets(text)
            val charOff = offsets.getOrElse(slot.afterParagraphIndex) { text.length }
            val nextChar = offsets.getOrElse(slot.afterParagraphIndex + 1) { text.length }
            offsetMid(charOff, nextChar)
        }
    }
}