package com.dspro.android.ui.notes

import com.dspro.android.ui.PaperDivider
import com.dspro.android.ui.paperBackground

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.dspro.android.ui.paperFastVerticalExpandFromBottom
import com.dspro.android.ui.paperFastVerticalShrinkToBottom
import com.dspro.android.ui.paperPressable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.verticalScroll
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.KeyboardHide
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.Snapshot
import com.dspro.android.ui.paperSecondaryText
import com.dspro.android.ui.paperAccentText
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import com.dspro.android.ai.InlineBusParser
import com.dspro.android.ui.chaos.insertCalendarEvent
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.ImageLayoutMath
import com.dspro.android.data.notes.AttachmentWidthPreset
import com.dspro.android.data.notes.NoteAttachmentBlockParser
import com.dspro.android.data.notes.NoteAttachmentMarkdown
import com.dspro.android.data.notes.NoteBlockDocument
import com.dspro.android.data.notes.NoteAttachmentReference
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.MarkdownText
import com.dspro.android.ui.MarkdownParser
import com.dspro.android.ui.inlineMarkdown
import kotlin.math.roundToInt

@Stable
internal class NoteDocument(markdown: String) {
    var value by mutableStateOf(TextFieldValue(markdown))
        private set
    val markdown by derivedStateOf { value.text }
    var scrollY by mutableIntStateOf(0)
    /** Active block-flow text caret: text block id to inner UTF-16 offset. */
    var blockFlowCaret: Pair<String, Int>? = null
    var revision by mutableIntStateOf(0)
        private set
    private val undoHistory = mutableStateListOf<TextFieldValue>()
    private val redoHistory = mutableStateListOf<TextFieldValue>()
    val canUndo by derivedStateOf { undoHistory.isNotEmpty() }
    val canRedo by derivedStateOf { redoHistory.isNotEmpty() }
    private var lastTypingAt: Long? = null

    fun edit(next: TextFieldValue, typing: Boolean = false) {
        val previous = value
        value = next
        if (previous.text == next.text) {
            if (previous.selection != next.selection && next.composition == null) lastTypingAt = null
            return
        }
        val now = SystemClock.uptimeMillis()
        if (!typing || lastTypingAt?.let { now - it < 700 } != true || undoHistory.isEmpty()) {
            undoHistory.add(previous)
            if (undoHistory.size > 60) undoHistory.removeAt(0)
        }
        redoHistory.clear()
        lastTypingAt = if (typing) now else null
        revision++
    }

    fun undo() = restore(undoHistory, redoHistory)
    fun redo() = restore(redoHistory, undoHistory)

    private fun restore(from: MutableList<TextFieldValue>, to: MutableList<TextFieldValue>) {
        if (from.isEmpty()) return
        to.add(value)
        value = from.removeAt(from.lastIndex).copy(composition = null)
        lastTypingAt = null
        revision++
    }

    fun resizeImage(start: Int, original: String, percent: Int, expectedRevision: Int): Boolean {
        if (revision != expectedRevision || value.composition != null ||
            !value.text.regionMatches(start, original, 0, original.length)) return false
        val reference = NoteAttachmentMarkdown.inlineReferences(original).singleOrNull()
            ?.takeIf { it.image && it.start == 0 && it.end == original.length } ?: return false
        if (reference.widthPercent == percent) return false
        return applyAttachmentReplacement(start, original, reference.markdown("attachment:${reference.id}", percent, reference.alignment))
    }

    fun cycleImageWidth(start: Int, original: String, expectedRevision: Int): Boolean {
        val reference = validatedReference(start, original, expectedRevision, imageOnly = true) ?: return false
        val next = AttachmentWidthPreset.cycle(reference.widthPercent).percent
        if (next == reference.widthPercent) return false
        return applyAttachmentReplacement(start, original, reference.markdown("attachment:${reference.id}", next, reference.alignment))
    }

    fun setImageWidth(start: Int, original: String, percent: Int, expectedRevision: Int): Boolean {
        val reference = validatedReference(start, original, expectedRevision, imageOnly = true) ?: return false
        if (reference.widthPercent == percent) return false
        return applyAttachmentReplacement(start, original, reference.markdown("attachment:${reference.id}", percent, reference.alignment))
    }

    fun cycleImageAlignment(start: Int, original: String, expectedRevision: Int): Boolean {
        val reference = validatedReference(start, original, expectedRevision, imageOnly = true) ?: return false
        if (reference.widthPercent >= 100) return false
        val next = AttachmentAlignment.cycle(reference.alignment)
        if (next == reference.alignment) return false
        return applyAttachmentReplacement(start, original, reference.markdown("attachment:${reference.id}", reference.widthPercent, next))
    }

    fun setImageAlignment(start: Int, original: String, alignment: AttachmentAlignment, expectedRevision: Int): Boolean {
        val reference = validatedReference(start, original, expectedRevision, imageOnly = true) ?: return false
        if (reference.widthPercent >= 100) return false
        val bias = ImageLayoutMath.alignmentToBias(alignment)
        if (reference.resolvedHorizontalBias() == bias &&
            reference.horizontalBias == null &&
            reference.alignment == alignment
        ) {
            return false
        }
        return applyAttachmentReplacement(
            start,
            original,
            reference.markdown(
                "attachment:${reference.id}",
                reference.widthPercent,
                alignment,
                bias = null,
            ),
        )
    }

    fun setImageLayout(
        start: Int,
        original: String,
        widthPercent: Int,
        horizontalBias: Float?,
        expectedRevision: Int,
    ): Boolean {
        val reference = validatedReference(start, original, expectedRevision, imageOnly = true) ?: return false
        val fraction = ImageLayoutMath.widthPercentToFraction(widthPercent)
        val resolved = ImageLayoutMath.resolvedBias(fraction, reference.alignment, horizontalBias)
        val layout = ImageLayoutMath.serializeLayout(fraction, resolved)
        if (reference.widthPercent == layout.widthPercent &&
            reference.alignment == layout.alignment &&
            reference.horizontalBias == layout.horizontalBias
        ) {
            return false
        }
        return applyAttachmentReplacement(
            start,
            original,
            reference.markdown(
                "attachment:${reference.id}",
                layout.widthPercent,
                layout.alignment,
                bias = layout.horizontalBias,
            ),
        )
    }

    fun moveAttachmentBlock(start: Int, original: String, up: Boolean, expectedRevision: Int): Boolean {
        if (revision != expectedRevision || value.composition != null ||
            !value.text.regionMatches(start, original, 0, original.length)) return false
        val imageId = NoteBlockDocument.imageBlockIdAtOffset(value.text, start) ?: return false
        val blocks = NoteBlockDocument.parse(value.text)
        val updated = NoteBlockDocument.stepMoveImage(blocks, imageId, if (up) -1 else 1) ?: return false
        val markdown = NoteBlockDocument.serialize(updated)
        if (markdown == value.text) return false
        edit(TextFieldValue(markdown, value.selection))
        return true
    }

    fun detachAttachment(start: Int, original: String, expectedRevision: Int): Boolean {
        if (revision != expectedRevision || value.composition != null ||
            !value.text.regionMatches(start, original, 0, original.length)) return false
        val updated = NoteAttachmentBlockParser.removeBlock(value.text, start) ?: return false
        fun map(offset: Int): Int = when {
            offset <= start -> offset.coerceAtMost(updated.length)
            offset >= start + original.length -> (offset - original.length).coerceAtMost(updated.length)
            else -> start.coerceAtMost(updated.length)
        }
        edit(TextFieldValue(updated, TextRange(map(value.selection.start), map(value.selection.end))))
        return true
    }

    private fun validatedReference(
        start: Int,
        original: String,
        expectedRevision: Int,
        imageOnly: Boolean,
    ): NoteAttachmentReference? {
        if (revision != expectedRevision || value.composition != null ||
            !value.text.regionMatches(start, original, 0, original.length)) return null
        return NoteAttachmentMarkdown.inlineReferences(original).singleOrNull()
            ?.takeIf { it.start == 0 && it.end == original.length && (!imageOnly || it.image) }
    }

    private fun applyAttachmentReplacement(start: Int, original: String, updated: String): Boolean {
        if (updated == original) return false
        val end = start + original.length
        val text = value.text.replaceRange(start, end, updated)
        fun map(offset: Int): Int = when {
            offset <= start -> offset
            offset >= end -> offset + updated.length - original.length
            else -> start + updated.length
        }
        edit(TextFieldValue(text, TextRange(map(value.selection.start), map(value.selection.end))))
        return true
    }

    fun readMarkdown(): String = value.text

    fun captureAttachment() = AttachmentInsertion(this, revision, value.selection)

    fun matches(query: String, caseSensitive: Boolean = false): List<Int> {
        if (query.isEmpty()) return emptyList()
        val result = mutableListOf<Int>()
        var from = 0
        while (from <= value.text.length - query.length) {
            val found = value.text.indexOf(query, from, ignoreCase = !caseSensitive)
            if (found < 0) break
            result.add(found)
            from = found + query.length
        }
        return result
    }

    fun selectMatch(start: Int, length: Int) {
        value = value.copy(selection = TextRange(start, start + length), composition = null)
        lastTypingAt = null
    }

    fun replaceMatch(start: Int, query: String, replacement: String, all: Boolean = false, caseSensitive: Boolean = false) {
        if (query.isEmpty()) return
        val source = value.text
        val positions = if (all) matches(query, caseSensitive) else listOf(start)
        val result = buildString {
            var cursor = 0
            for (position in positions) {
                if (position < cursor || position < 0 || position + query.length > source.length) continue
                if (!source.regionMatches(position, query, 0, query.length, ignoreCase = !caseSensitive)) continue
                append(source, cursor, position); append(replacement); cursor = position + query.length
            }
            append(source, cursor, source.length)
        }
        if (result != source) edit(TextFieldValue(result, TextRange(value.selection.start.coerceIn(0, result.length))))
    }
}

internal class AttachmentInsertion(
    private val document: NoteDocument,
    private val revision: Int,
    private val selection: TextRange,
) {
    fun matches(current: NoteDocument?): Boolean =
        current === document && document.revision == revision && document.value.composition == null

    fun insert(reference: String): Boolean {
        if (!matches(document)) return false
        val source = document.readMarkdown()
        if (NoteAttachmentMarkdown.inlineReferences(reference).any { it.image }) {
            val blocks = NoteBlockDocument.parse(source)
            val anchor = document.blockFlowCaret
                ?: NoteBlockDocument.textAnchorForOffset(blocks, selection.min)
                ?: NoteBlockDocument.defaultTextAnchor(blocks)
            if (anchor != null && (NoteBlockDocument.hasImageBlocks(source) || document.blockFlowCaret != null)) {
                val updated = NoteBlockDocument.insertImageReference(source, anchor.first, anchor.second, reference)
                    ?: return false
                if (updated == source) return false
                val imageStart = updated.indexOf("attachment:").takeIf { it >= 0 } ?: updated.length
                document.edit(document.value.copy(selection = selection))
                document.edit(TextFieldValue(updated, TextRange(imageStart.coerceIn(0, updated.length))))
                return true
            }
        }
        val before = if (selection.min == 0 || source[selection.min - 1] == '\n') "" else "\n"
        val followingBreak = when {
            source.startsWith("\r\n", selection.max) -> 2
            source.getOrNull(selection.max) == '\n' -> 1
            else -> 0
        }
        val after = if (followingBreak == 0) "\n" else ""
        val text = source.replaceRange(selection.min, selection.max, before + reference + after)
        val caret = selection.min + before.length + reference.length + maxOf(1, followingBreak)
        // Record the captured selection in the undo entry even if focus moved in the picker.
        document.edit(document.value.copy(selection = selection))
        document.edit(TextFieldValue(text, TextRange(caret)))
        return true
    }
}

private enum class EditorToolPanel { NONE, FORMAT, INSERT }

@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
internal fun ContinuousNoteEditor(
    document: NoteDocument,
    isEditing: Boolean,
    focusBody: Boolean,
    onFocusApplied: () -> Unit,
    onEditBody: (Int?) -> Unit,
    dismissInput: () -> Unit,
    header: @Composable (clearImageSelection: () -> Unit) -> Unit,
    onEnterImageEditMode: () -> Unit = {},
    onWikiLink: (String) -> Unit,
    modifier: Modifier = Modifier,
    attachments: List<com.dspro.android.data.notes.AttachmentEntity> = emptyList(),
    attachmentFiles: com.dspro.android.data.notes.NoteAttachmentFiles? = null,
    attachmentBusy: Boolean = false,
    attachmentMenuOpen: Boolean = false,
    onAttachmentAnchor: (IntRect) -> Unit = {},
    onAttachmentMenu: (AttachmentInsertion) -> Unit = {},
    onCollaborate: (TextFieldValue) -> Unit,
    onMarkdownGuide: () -> Unit = {},
    onDerived: () -> Unit = {},
    undoOverlay: @Composable () -> Unit = {},
    onImageExport: (com.dspro.android.data.notes.AttachmentEntity) -> Unit = {},
    onImageReplace: (AttachmentInsertion) -> Unit = {},
    onAttachmentPrune: () -> Unit = {},
    navChromeBottomInWindow: Float = 0f,
) {
    val c = Dsh.colors
    var activeToolPanel by remember(document) { mutableStateOf(EditorToolPanel.NONE) }
    var lastToolPanel by remember(document) { mutableStateOf(EditorToolPanel.FORMAT) }
    fun togglePanel(panel: EditorToolPanel) {
        lastToolPanel = panel
        activeToolPanel = if (activeToolPanel == panel) EditorToolPanel.NONE else panel
    }
    var showFind by remember(document) { mutableStateOf(false) }
    var showWikiLinks by remember(document) { mutableStateOf(false) }
    var query by remember(document) { mutableStateOf("") }
    var replacement by remember(document) { mutableStateOf("") }
    var activeMatch by remember(document) { mutableIntStateOf(0) }
    val markdown = document.markdown
    val matches = remember(markdown, query) { document.matches(query) }
    var editorFocused by remember(document) { mutableStateOf(false) }
    val wikiLinks = remember(markdown) {
        Regex("\\[\\[([^\\]]+)\\]\\]").findAll(markdown).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.distinct().toList()
    }
    val hostView = androidx.compose.ui.platform.LocalView.current
    val scroll = rememberScrollState(Snapshot.withoutReadObservation { document.scrollY })
    var blockImageDragging by remember(document) { mutableStateOf(false) }
    val scrollScope = rememberCoroutineScope()
    val screenHeightPx = with(androidx.compose.ui.platform.LocalDensity.current) {
        androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp.toPx()
    }
    LaunchedEffect(document, scroll) {
        snapshotFlow { scroll.value }.collect { document.scrollY = it }
    }
    val scrolling by remember(scroll) { derivedStateOf { scroll.isScrollInProgress } }
    val latestScrolling by rememberUpdatedState(scrolling)
    val hasMarkdownTable = remember(markdown) {
        MarkdownParser.blocks(markdown).any { it is com.dspro.android.ui.MdBlock.Table }
    }
    val hasNonImageAttachment = remember(markdown) {
        NoteAttachmentMarkdown.references(markdown).any { !it.image }
    }
    val blockFlowImages = remember(markdown) {
        NoteBlockDocument.hasImageBlocks(markdown) && !hasMarkdownTable
    }
    val rendersRichContent = remember(markdown) {
        hasMarkdownTable || (hasNonImageAttachment && !blockFlowImages)
    }
    val imageAttachments = remember(attachments) { attachments.filter { it.mime.startsWith("image/") } }
    var galleryViewing by remember(document) { mutableStateOf<Pair<Int, List<com.dspro.android.data.notes.AttachmentEntity>>?>(null) }
    // Keep the native widget mounted while an attachment or table is edited.
    var editingRichContent by remember(document, isEditing) { mutableStateOf(rendersRichContent) }
    SideEffect { if (isEditing && rendersRichContent) editingRichContent = true }

    fun format(prefix: String, suffix: String? = null) {
        val value = document.value
        if (value.composition != null) return
        document.edit(if (suffix == null) formatLine(value, prefix) else formatInline(value, prefix, suffix))
    }

    fun formatLinePrefix(prefix: String, existingLength: Int?) {
        val value = document.value
        if (value.composition == null) document.edit(formatLine(value, prefix, existingLength))
    }

    val field = document.value
    val lineStart = field.text.lastIndexOf('\n', field.selection.min - 1) + 1
    val lineEnd = field.text.indexOf('\n', lineStart).takeIf { it >= 0 } ?: field.text.length
    val line = field.text.substring(lineStart, lineEnd)
    val context = androidx.compose.ui.platform.LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current

    var imageSelection by remember(document) { mutableStateOf<ImageSpanSelection?>(null) }
    var imageToolbarOverlay by remember { mutableStateOf<ImageBlockToolbarOverlay?>(null) }
    var imageToolbarWidthPx by remember { mutableFloatStateOf(0f) }
    var editorViewportInWindow by remember { mutableStateOf<Rect?>(null) }
    var headerBottomInWindow by remember { mutableFloatStateOf(0f) }
    var bottomChromeTopInWindow by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    val imageToolbarNavBottomInWindow = navChromeBottomInWindow
    BackHandler(enabled = imageSelection != null) { imageSelection = null }
    val selectedAttachment = remember(imageSelection, attachments) {
        imageSelection?.let { selection ->
            NoteAttachmentMarkdown.inlineReferences(selection.source).singleOrNull()
                ?.let { reference -> attachments.firstOrNull { it.id == reference.id } }
        }
    }

    val inlineAction = remember(line, lineStart, lineEnd, field.selection.collapsed, field.composition != null, editorFocused) {
        if (!editorFocused || !field.selection.collapsed || field.composition != null || line.length > 2000) null
        else InlineBusParser.calculation(line)?.let { result ->
            PaperInlineAction(lineEnd, "= ${result.result}") {
                if (document.value.text.regionMatches(lineStart, line, 0, line.length)) {
                    document.insertAt(lineStart + result.end, " = ${result.result}")
                }
            }
        } ?: InlineBusParser.calendarTime(line)?.let { start ->
            PaperInlineAction(lineEnd, "+ 日历") { insertCalendarEvent(context, line, start) }
        }
    }

    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier
                .weight(1f)
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    val topLeft = coords.localToWindow(Offset.Zero)
                    val size = coords.size
                    editorViewportInWindow = Rect(
                        topLeft.x,
                        topLeft.y,
                        topLeft.x + size.width,
                        topLeft.y + size.height,
                    )
                },
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll, enabled = !blockImageDragging)
                    .pointerInput(imageSelection) {
                        val clear = imageSelection != null
                        if (clear) {
                            detectTapGestures { imageSelection = null }
                        }
                    },
            ) {
                Box(Modifier.onGloballyPositioned { headerBottomInWindow = it.boundsInWindow().bottom }) {
                    header { imageSelection = null }
                }
                val updateFocus: (Boolean) -> Unit = { editorFocused = it }
                if (blockFlowImages) {
                    NoteBlockFlowBody(
                        document, attachments, attachmentFiles, isEditing, focusBody, onFocusApplied, onEditBody,
                        Modifier.fillMaxWidth().heightIn(min = 64.dp), updateFocus, imageSelection,
                        onImageSelection = { imageSelection = it },
                        onDetachImage = { imageId ->
                            val blocks = NoteBlockDocument.parse(document.markdown)
                            val span = NoteBlockDocument.imageReferenceSpan(blocks, imageId) ?: return@NoteBlockFlowBody
                            if (document.detachAttachment(span.first, span.second, document.revision)) {
                                imageSelection = null
                                onAttachmentPrune()
                            }
                        },
                        onOpenGallery = { index ->
                            focusManager.clearFocus()
                            keyboard?.hide()
                            galleryViewing = index to imageAttachments
                        },
                        onEnterImageEditMode = onEnterImageEditMode,
                        onDragEdgeScroll = { fingerY ->
                            when {
                                fingerY < 72f -> scrollScope.launch { scroll.scroll { scrollBy(-28f) } }
                                fingerY > screenHeightPx - 72f -> scrollScope.launch { scroll.scroll { scrollBy(28f) } }
                            }
                        },
                        onImageDragActive = { blockImageDragging = it },
                        editorViewportInWindow = editorViewportInWindow,
                        measuredToolbarWidthPx = imageToolbarWidthPx,
                        onImageToolbarOverlay = { imageToolbarOverlay = it },
                        topChromeBottomInWindow = imageToolbarNavBottomInWindow,
                        bottomChromeTopInWindow = bottomChromeTopInWindow,
                    )
                } else if (rendersRichContent || isEditing && editingRichContent) {
                    LiveMarkdownBody(
                        document, attachments, attachmentFiles,
                        isEditing = isEditing, focusBody = focusBody, onFocusApplied = onFocusApplied,
                        onEditAt = onEditBody, modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                        onFocus = updateFocus, suggestion = null, paperInlineAction = inlineAction,
                        onInteraction = {}, onAcceptSuggestion = {},
                        imageSelection = imageSelection,
                        onImageSelection = { imageSelection = it },
                        imageToolbar = { selection, barModifier ->
                            NoteImageAttachmentToolbar(
                                selection = selection,
                                document = document,
                                row = selectedAttachment,
                                onDismiss = { imageSelection = null },
                                onReplace = {
                                    imageSelection = null
                                    onImageReplace(document.captureAttachment())
                                },
                                onPreview = {
                                    val ref = NoteAttachmentMarkdown.references(document.markdown)
                                        .firstOrNull { selection.start in it.start until it.end }
                                    val index = imageAttachments.indexOfFirst { it.id == ref?.id }.coerceAtLeast(0)
                                    galleryViewing = index to imageAttachments
                                },
                                onExport = {
                                    selectedAttachment?.let(onImageExport)
                                    imageSelection = null
                                },
                                onDetached = onAttachmentPrune,
                                modifier = barModifier,
                            )
                        },
                    )
                } else {
                    ComposeNoteBody(document, isEditing, focusBody, onFocusApplied, onEditBody, updateFocus,
                        null, inlineAction, onAcceptSuggestion = {})
                }
                Spacer(Modifier.height(96.dp))
            }
            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp)) { undoOverlay() }
            imageToolbarOverlay?.let { overlay ->
                Popup(
                    popupPositionProvider = ImageBlockCapsulePopupPositionProvider(
                        windowLeftPx = overlay.placement.leftPx,
                        windowTopPx = overlay.placement.topPx,
                        edgePaddingPx = with(androidx.compose.ui.platform.LocalDensity.current) { 12.dp.toPx() },
                    ),
                    onDismissRequest = {},
                    properties = PopupProperties(focusable = false, dismissOnBackPress = false),
                ) {
                    NoteImageBlockCapsuleToolbar(
                        activeAlignment = overlay.activeAlignment,
                        onAlign = overlay.onAlign,
                        onDelete = overlay.onDelete,
                        modifier = Modifier.onSizeChanged { imageToolbarWidthPx = it.width.toFloat() },
                    )
                }
            }
        }
        if (attachmentFiles != null) {
            galleryViewing?.let { (index, images) ->
                val pageRow = images.getOrNull(index)
                NoteGalleryViewer(
                    files = attachmentFiles,
                    images = images,
                    startIndex = index,
                    onClose = { galleryViewing = null },
                    onReplace = {
                        pageRow?.let {
                            val blocks = NoteBlockDocument.parse(document.markdown)
                            val span = NoteBlockDocument.imageReferenceSpan(blocks, it.id)
                            if (span != null) {
                                document.edit(document.value.copy(selection = TextRange(span.first)))
                            }
                        }
                        onImageReplace(document.captureAttachment())
                    },
                )
            }
        }
        val inline = remember(line, c) {
            inlineMarkdown(line, c.primary, c.codeBg, showSyntax = true).spanStyles
        }
        val selectionStart = field.selection.min - lineStart
        val selectionEnd = field.selection.max - lineStart
        val activeSpans = if (editorFocused) inline.filter { it.start <= selectionStart && it.end >= selectionEnd } else emptyList()
        val pendingEmphasis = if (editorFocused && field.selection.collapsed) {
            val before = line.take(selectionStart).takeLastWhile { it == '*' }.length
            val after = line.drop(selectionStart).takeWhile { it == '*' }.length
            before.takeIf { it == after && it in 1..3 } ?: 0
        } else 0
        val toolbarColors = IconButtonDefaults.iconButtonColors(
            contentColor = MaterialTheme.colorScheme.paperSecondaryText,
            disabledContentColor = c.onSurfaceVariant.copy(alpha = 0.35f),
        )
        Surface(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxWidth()
                .onGloballyPositioned { bottomChromeTopInWindow = it.boundsInWindow().top }
                .pointerInput(imageSelection) {
                    if (imageSelection != null) {
                        detectTapGestures { imageSelection = null }
                    }
                },
            color = MaterialTheme.colorScheme.paperBackground,
        ) {
            Column {
                PaperDivider()
                AnimatedVisibility(
                    visible = activeToolPanel != EditorToolPanel.NONE,
                    enter = paperFastVerticalExpandFromBottom(),
                    exit = paperFastVerticalShrinkToBottom(),
                ) {
                    val panel = if (activeToolPanel == EditorToolPanel.NONE) lastToolPanel else activeToolPanel
                    key(panel) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Row(
                                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (panel == EditorToolPanel.FORMAT) {
                                        val heading = MarkdownParser.headingLevel(line)
                                        for (level in 1..3) {
                                            EditorTool("H$level", "$level 级标题", editorFocused && heading == level) {
                                                val prefix = "#".repeat(level) + " "
                                                val existingLength = heading?.let {
                                                    val markerEnd = line.indexOf('#') + it
                                                    markerEnd + line.drop(markerEnd).takeWhile(Char::isWhitespace).length
                                                }
                                                formatLinePrefix(if (heading == level) "" else prefix, existingLength)
                                            }
                                        }
                                        EditorTool("B", "粗体", pendingEmphasis >= 2 || activeSpans.any { it.item.fontWeight == FontWeight.Bold }) {
                                            format("**", "**")
                                        }
                                        EditorTool("I", "斜体", pendingEmphasis % 2 != 0 || activeSpans.any { it.item.fontStyle == FontStyle.Italic }) {
                                            format("*", "*")
                                        }
                                        EditorTool("S", "删除线", activeSpans.any { it.item.textDecoration == TextDecoration.LineThrough }) { format("~~", "~~") }
                                        val taskLine = line.startsWith("- [ ] ") || line.startsWith("- [x] ", ignoreCase = true)
                                        EditorTool("☐", "任务列表", editorFocused && taskLine) { format("- [ ] ") }
                                        val unordered = MarkdownParser.unorderedPrefix(line)
                                        val ordered = MarkdownParser.orderedPrefix(line)
                                        EditorTool("•", "无序列表", editorFocused && unordered != null && !taskLine) { format("- ") }
                                        EditorTool("1.", "有序列表", editorFocused && ordered != null) {
                                            formatLinePrefix(if (ordered == null) "1. " else "", ordered)
                                        }
                                        EditorTool("缩进 →", "增加缩进") { document.edit(indentLines(document.value, false)) }
                                        EditorTool("← 退格", "减少缩进") { document.edit(indentLines(document.value, true)) }
                                        EditorTool("❝", "引用", editorFocused && MarkdownParser.quotePrefix(line) != null) { format("> ") }
                                        EditorTool("</>", "行内代码", activeSpans.any { it.item.fontFamily == FontFamily.Monospace }) { format("`", "`") }
                                        EditorTool("```", "代码块") { insertMarkdownExample(document, "```\n\n```", block = true, caretOffset = 4) }
                                        IconButton(onClick = { showFind = true }, colors = toolbarColors) {
                                            Icon(Icons.Outlined.Search, "在笔记中查找和替换", Modifier.size(20.dp))
                                        }
                                    } else {
                                        IconButton(
                                            onClick = {
                                                (hostView.findFocus() as? MarkdownInput)?.finishComposition()
                                                onAttachmentMenu(document.captureAttachment())
                                            },
                                            enabled = !attachmentBusy,
                                            colors = if (attachmentMenuOpen) IconButtonDefaults.iconButtonColors(
                                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                                contentColor = c.onSurfaceVariant,
                                            ) else toolbarColors,
                                            modifier = Modifier.size(48.dp).onGloballyPositioned {
                                                val position = it.positionInRoot()
                                                onAttachmentAnchor(IntRect(IntOffset(position.x.roundToInt(), position.y.roundToInt()), it.size))
                                            },
                                        ) { Icon(Icons.Outlined.Add, "添加附件", Modifier.size(20.dp)) }
                                        EditorTool("—", "分隔线") { insertMarkdownExample(document, "---", block = true) }
                                        EditorTool("[[ ]]", "插入笔记双链") { format("[[", "]]") }
                                        EditorTool("链接", "插入链接") { format("[", "](url)") }
                                        if (wikiLinks.isNotEmpty()) {
                                            EditorTool("打开双链", "打开笔记双链", showWikiLinks) { showWikiLinks = true }
                                        }
                                    }
                                }
                                if (panel == EditorToolPanel.FORMAT) TextButton(onClick = onMarkdownGuide) {
                                    Text("? 语法", maxLines = 1)
                                }
                            }
                            PaperDivider()
                        }
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (isEditing) {
                        IconButton(onClick = dismissInput, colors = toolbarColors, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Outlined.KeyboardHide, "收起键盘", Modifier.size(19.dp))
                        }
                        IconButton(
                            onClick = { document.undo() }, enabled = document.canUndo && field.composition == null,
                            colors = toolbarColors, modifier = Modifier.size(38.dp),
                        ) { Icon(Icons.AutoMirrored.Outlined.Undo, "撤销", Modifier.size(18.dp)) }
                        IconButton(
                            onClick = { document.redo() }, enabled = document.canRedo && field.composition == null,
                            colors = toolbarColors, modifier = Modifier.size(38.dp),
                        ) { Icon(Icons.AutoMirrored.Outlined.Redo, "重做", Modifier.size(18.dp)) }
                    } else {
                        IconButton(onClick = { onEditBody(null) }, colors = toolbarColors, modifier = Modifier.size(38.dp)) {
                            Icon(Icons.Outlined.Edit, "编辑", Modifier.size(19.dp))
                        }
                    }
                    EditorPanelIcon("格式", activeToolPanel == EditorToolPanel.FORMAT,
                        onClick = { togglePanel(EditorToolPanel.FORMAT) }) {
                        Text("Aa", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    EditorPanelIcon("插入", activeToolPanel == EditorToolPanel.INSERT,
                        onClick = { togglePanel(EditorToolPanel.INSERT) }) {
                        Icon(Icons.Outlined.Add, null, Modifier.size(20.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    val derivedSource = remember { MutableInteractionSource() }
                    TextButton(
                        onClick = { dismissInput(); onDerived() },
                        interactionSource = derivedSource,
                        modifier = Modifier.paperPressable(interactionSource = derivedSource),
                        contentPadding = PaddingValues(horizontal = 5.dp),
                    ) {
                        Text("AI 视图", maxLines = 1, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.paperSecondaryText)
                    }
                    val aiSource = remember { MutableInteractionSource() }
                    Button(
                        onClick = { onCollaborate(document.value); dismissInput() },
                        interactionSource = aiSource,
                        modifier = Modifier.paperPressable(interactionSource = aiSource),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.paperAccentText),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("✦ AI", maxLines = 1, style = MaterialTheme.typography.labelMedium) }
                }
            }
        }
    }
    if (showFind) AlertDialog(
        onDismissRequest = { showFind = false },
        title = { Text("查找和替换") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it; activeMatch = 0 }, label = { Text("查找") }, singleLine = true)
                OutlinedTextField(replacement, { replacement = it }, label = { Text("替换为") }, singleLine = true)
                Text(if (query.isBlank()) "输入内容开始查找" else "${matches.size} 个匹配", color = Dsh.colors.muted)
                Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = { if (matches.isNotEmpty()) { activeMatch = (activeMatch - 1 + matches.size) % matches.size; document.selectMatch(matches[activeMatch], query.length) } }, enabled = matches.isNotEmpty()) { Text("上一个") }
                        TextButton(onClick = { if (matches.isNotEmpty()) { activeMatch = (activeMatch + 1) % matches.size; document.selectMatch(matches[activeMatch], query.length) } }, enabled = matches.isNotEmpty()) { Text("下一个") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        TextButton(onClick = { if (matches.isNotEmpty()) document.replaceMatch(matches[activeMatch.coerceIn(0, matches.lastIndex)], query, replacement) }, enabled = matches.isNotEmpty()) { Text("替换") }
                        TextButton(onClick = { document.replaceMatch(0, query, replacement, all = true); activeMatch = 0 }, enabled = matches.isNotEmpty()) { Text("全部替换") }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showFind = false }) { Text("完成") } },
    )
    if (showWikiLinks) AlertDialog(
        onDismissRequest = { showWikiLinks = false },
        title = { Text("笔记双链") },
        text = {
            if (wikiLinks.isEmpty()) Text("这篇笔记还没有 [[双链]]", color = Dsh.colors.muted)
            else Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                wikiLinks.forEach { target ->
                    TextButton(onClick = { showWikiLinks = false; onWikiLink(target) }) { Text("打开《$target》") }
                }
            }
        },
        confirmButton = { TextButton(onClick = { showWikiLinks = false }) { Text("完成") } },
    )
}

/** An overlay in the editor window keeps the native input connection focused. */
@Composable
internal fun AttachmentMenu(
    anchor: IntRect,
    onDismiss: () -> Unit,
    onAttach: () -> Unit,
    onPhoto: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BackHandler(onBack = onDismiss)
    Box(modifier) {
        Box(Modifier.matchParentSize().pointerInput(onDismiss) { detectTapGestures { onDismiss() } })
        Layout(
            modifier = Modifier.matchParentSize(),
            content = {
                Surface(
                    shape = MaterialTheme.shapes.extraSmall, color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = 6.dp,
                    modifier = Modifier.widthIn(min = 176.dp, max = 240.dp).semantics { contentDescription = "附件菜单" },
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                        DropdownMenuItem(text = { Text("选择文件") }, onClick = onAttach)
                        DropdownMenuItem(text = { Text("选择照片") }, onClick = onPhoto)
                    }
                }
            },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val above = anchor.top.coerceIn(0, height)
            val below = (height - anchor.bottom).coerceIn(0, height)
            val preferAbove = above >= 112.dp.roundToPx() || above >= below
            val menu = measurables.single().measure(Constraints(maxWidth = width, maxHeight = if (preferAbove) above else below))
            val left = if (layoutDirection == LayoutDirection.Ltr) anchor.left else anchor.right - menu.width
            val top = if (preferAbove) anchor.top - menu.height else anchor.bottom
            layout(width, height) {
                menu.place(left.coerceIn(0, width - menu.width), top.coerceIn(0, height - menu.height))
            }
        }
    }
}

@Composable
private fun EditorPanelIcon(
    label: String, active: Boolean, onClick: () -> Unit, icon: @Composable () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(38.dp).semantics { contentDescription = label; selected = active },
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.primaryContainer else Color.Transparent,
            contentColor = if (active) MaterialTheme.colorScheme.paperAccentText else Dsh.colors.onSurfaceVariant,
        )) {
        icon()
    }
}

@Composable
private fun EditorTool(text: String, description: String, active: Boolean = false, onClick: () -> Unit) {
    val c = Dsh.colors
    TextButton(
        onClick = onClick,
        modifier = Modifier.defaultMinSize(minWidth = 44.dp).semantics {
            contentDescription = description
            if (active) selected = true
        },
        shape = CircleShape,
        colors = ButtonDefaults.textButtonColors(
            containerColor = if (active) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent,
            contentColor = c.onSurfaceVariant,
        ),
        contentPadding = PaddingValues(horizontal = 8.dp),
    ) { Text(text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
}

internal class NoteLineRenderer(private val accent: Color, private val codeBg: Color) {
    private val lines = android.util.LruCache<Pair<String, Boolean>, AnnotatedString>(4096)

    fun render(source: String, activeLineStart: Int): AnnotatedString = buildAnnotatedString {
        var offset = 0
        var fence: String? = null
        source.splitToSequence('\n').forEachIndexed { index, line ->
            if (index > 0) append('\n')
            val fenceMarker = line.trimStart().takeWhile { it == '`' || it == '~' }
                .takeIf { MarkdownParser.isFence(line) }
            if (fence != null || fenceMarker != null || MarkdownParser.isIndentedCode(line)) {
                val start = length
                append(line)
                if (line.isNotEmpty()) addStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg), start, length)
                val opened = fence
                if (opened == null) fence = fenceMarker
                else if (fenceMarker?.startsWith(opened) == true && line.trimStart().drop(fenceMarker.length).isBlank()) fence = null
            } else {
                val key = line to (offset == activeLineStart)
                append(lines.get(key) ?: styledLine(line, key.second).also { lines.put(key, it) })
            }
            offset += line.length + 1
        }
    }

    private fun styledLine(line: String, active: Boolean): AnnotatedString = buildAnnotatedString {
        val heading = MarkdownParser.headingLevel(line)
        val indent = line.takeWhile { it == ' ' || it == '\t' }.length
        val unorderedEnd = MarkdownParser.unorderedPrefix(line)
        val orderedEnd = MarkdownParser.orderedPrefix(line)
        val unordered = unorderedEnd != null
        val listPrefix = when {
            unordered -> indent + 2
            orderedEnd != null -> orderedEnd
            else -> 0
        }
        val prefix = when {
            heading != null -> line.indexOfFirst { it == '#' } + heading + 1
            MarkdownParser.quotePrefix(line) != null -> MarkdownParser.quotePrefix(line)!!
            listPrefix > 0 -> listPrefix
            else -> 0
        }
        if (unordered) {
            append(line.take(indent))
            append('•')
            append(line.substring(indent + 1, prefix))
        } else if (orderedEnd != null) {
            append(line.take(prefix))
        } else if (heading != null || MarkdownParser.quotePrefix(line) != null) {
            append(if (active) line.take(prefix) else "\u200B".repeat(prefix))
        } else append(line.take(prefix))
        append(inlineMarkdown(line.drop(prefix), accent, codeBg, showSyntax = true, hideMarkers = !active))
        if (heading != null) {
            val size = when (heading) { 1 -> 22.sp; 2 -> 19.sp; else -> 17.sp }
            addStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = size), prefix, length)
        }
        if (MarkdownParser.quotePrefix(line) != null && length > prefix) addStyle(SpanStyle(color = accent), prefix, length)
    }
}

internal fun formatInline(value: TextFieldValue, prefix: String, suffix: String): TextFieldValue {
    val source = value.text
    var start = value.selection.min
    var end = value.selection.max
    val emphasis = prefix == "*" || prefix == "**"
    if (emphasis) {
        while (start < end && source[start].isWhitespace()) start++
        while (end > start && source[end - 1].isWhitespace()) end--
    }

    val selected = source.substring(start, end)
    if (emphasis && ('\n' in selected || selected.hasEmphasis(prefix.length))) {
        val formatted = selected.split('\n').joinToString("\n") { line ->
            val core = line.trim()
            val styled = when {
                core.isEmpty() -> core
                core.hasEmphasis(prefix.length) -> core.drop(prefix.length).dropLast(suffix.length)
                else -> "$prefix$core$suffix"
            }
            if (core.isEmpty()) line else line.replaceFirst(core, styled)
        }
        return TextFieldValue(source.replaceRange(start, end, formatted), TextRange(start, start + formatted.length))
    }

    val before = start - prefix.length
    val wrapped = before >= 0 && source.startsWith(prefix, before) && source.startsWith(suffix, end)
    val hasOuterEmphasis = !emphasis || start == end ||
        matchingEmphasis(
            source.take(start).takeLastWhile { it == '*' }.length,
            source.drop(end).takeWhile { it == '*' }.length,
            prefix.length,
        )
    if (wrapped && hasOuterEmphasis) {
        return TextFieldValue(source.replaceRange(before, end + suffix.length, selected), TextRange(before, before + selected.length))
    }
    return TextFieldValue(
        source.replaceRange(start, end, prefix + selected + suffix),
        TextRange(start + prefix.length, end + prefix.length),
    )
}

private fun String.hasEmphasis(length: Int): Boolean {
    val left = takeWhile { it == '*' }.length
    val right = takeLastWhile { it == '*' }.length
    return this.length > left + right && matchingEmphasis(left, right, length)
}

private fun matchingEmphasis(left: Int, right: Int, length: Int): Boolean =
    left == right && left in 1..3 && (left and length) != 0

private fun formatLine(value: TextFieldValue, prefix: String, existingLength: Int? = null): TextFieldValue {
    val start = value.selection.min
    val lineStart = value.text.lastIndexOf('\n', start - 1) + 1
    val removing = existingLength == null && value.text.startsWith(prefix, lineStart)
    val replaced = existingLength ?: if (removing) prefix.length else 0
    val inserted = if (removing) "" else prefix
    val newText = value.text.replaceRange(lineStart, lineStart + replaced, inserted)
    val shift = inserted.length - replaced
    val selection = value.selection
    return TextFieldValue(newText, TextRange(
        (selection.start + shift).coerceAtLeast(lineStart),
        (selection.end + shift).coerceAtLeast(lineStart),
    ))
}

private val pairMap get() = typingPairs

private fun pairedDelete(old: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (old.composition != null || next.composition != null || !old.selection.collapsed) return next
    val cursor = old.selection.start
    if (cursor <= 0 || next.text.length != old.text.length - 1 ||
        !next.selection.collapsed || next.selection.start != cursor - 1
    ) return next

    if (next.text != old.text.removeRange(cursor - 1, cursor)) return next
    val right = old.text.getOrNull(cursor) ?: return next
    if (pairMap[old.text[cursor - 1]] == right) {
        return TextFieldValue(old.text.removeRange(cursor - 1, cursor + 1), TextRange(cursor - 1))
    }
    if (cursor >= 2 && old.text.substring(cursor - 2, cursor) == "[]" && right == '(') {
        val close = old.text.indexOf(')', cursor + 1)
        if (close > cursor) {
            return TextFieldValue(old.text.removeRange(cursor - 2, close + 1), TextRange(cursor - 2))
        }
    }
    return next
}

/** Only a single committed keystroke is transformed. Multi-character paste and IME composition pass through. */
internal fun automaticEdit(old: TextFieldValue, next: TextFieldValue): TextFieldValue {
    if (old.composition != null || next.composition != null) return next
    val start = old.selection.min
    val end = old.selection.max
    val inserted = next.text.length - (old.text.length - (end - start))
    val singleInsertion = inserted == 1 && next.selection.collapsed && next.selection.start == start + 1 &&
        next.text.take(start) == old.text.take(start) && next.text.drop(start + 1) == old.text.drop(end)
    if (!singleInsertion) return pairedDelete(old, next)
    val char = next.text[start]
    val lineStart = old.text.lastIndexOf('\n', start - 1) + 1
    val line = old.text.substring(lineStart, start)
    val inCode = insideFence(old.text, start) || (line.startsWith("    ") && listMarker.find(line) == null)
    if (char == '\n' && old.selection.collapsed && !inCode) {
        val marker = listMarker.find(line) ?: return next
        val body = line.substring(marker.range.last + 1)
        if (body.isBlank()) {
            val indent = marker.groupValues[1]
            return TextFieldValue(old.text.replaceRange(lineStart, start, "\n" + indent), TextRange(lineStart + 1 + indent.length))
        }
        val number = marker.groupValues[3]
        val token = if (number.isEmpty()) marker.groupValues[2] else ((number.toLongOrNull() ?: return next) + 1).toString() + marker.groupValues[4]
        val task = if (marker.groupValues[5].isNotEmpty()) "[ ] " else ""
        val prefix = marker.groupValues[1] + token + " " + task
        return TextFieldValue(next.text.substring(0, start + 1) + prefix + next.text.substring(start + 1), TextRange(start + 1 + prefix.length))
    }
    if (inCode && char !in "([{'\"") return next
    val pairs = if (inCode) codePairs else typingPairs
    if (!inCode && old.selection.collapsed && char in "*_~" && old.text.getOrNull(start - 1) == char && old.text.getOrNull(start) == char && old.text.getOrNull(start - 2) != char) {
        return TextFieldValue(old.text.substring(0, start) + "$char$char" + old.text.substring(start), TextRange(start + 1))
    }
    if (char == '`' && line.trim() == "``") return next
    // Skip an existing closer. Do not apply to selections or word-internal apostrophes.
    if (old.selection.collapsed && char in pairs.values && old.text.getOrNull(start) == char &&
        !(char == '\'' && old.text.getOrNull(start - 1)?.isLetterOrDigit() == true)) {
        return old.copy(selection = TextRange(start + 1), composition = null)
    }
    val close = pairs[char] ?: return next
    if (!old.selection.collapsed) {
        val selected = old.text.substring(start, end)
        return TextFieldValue(old.text.replaceRange(start, end, "$char$selected$close"), TextRange(start + 1, end + 1))
    }
    val previous = old.text.getOrNull(start - 1)
    val following = old.text.getOrNull(start)
    if (char in "'\"*_`" && previous?.isLetterOrDigit() == true) return next
    if (following != null && !following.isWhitespace() && following !in ")]}>，。！？,.;:!?\"'”’") return next
    return TextFieldValue(next.text.substring(0, start + 1) + close + next.text.substring(start + 1), TextRange(start + 1))
}

private val codePairs = mapOf('(' to ')', '[' to ']', '{' to '}', '\'' to '\'', '"' to '"')
private val typingPairs = codePairs + mapOf('“' to '”', '‘' to '’', '`' to '`', '*' to '*', '_' to '_', '~' to '~')
private val listMarker = Regex("^([ \\t]*)(?:([-+*])|([0-9]{1,9})([.)]))[ \\t]+(\\[[ xX]\\][ \\t]+)?")

private fun insideFence(text: String, cursor: Int): Boolean {
    var fence: Pair<Char, Int>? = null
    text.take(cursor).lineSequence().forEach { line ->
        val trimmed = line.trimStart()
        if (line.length - trimmed.length <= 3 && trimmed.firstOrNull() in listOf('`', '~')) {
            val char = trimmed.first()
            val count = trimmed.takeWhile { it == char }.length
            if (count >= 3) {
                val opened = fence
                if (opened == null) fence = char to count
                else if (opened.first == char && count >= opened.second && trimmed.drop(count).isBlank()) fence = null
            }
        }
    }
    return fence != null
}

internal fun indentLines(value: TextFieldValue, outdent: Boolean): TextFieldValue {
    if (value.composition != null) return value
    val first = value.text.lastIndexOf('\n', value.selection.min - 1) + 1
    val last = if (!value.selection.collapsed && value.selection.max > first && value.text.getOrNull(value.selection.max - 1) == '\n') value.selection.max - 1 else value.selection.max
    val end = value.text.indexOf('\n', last).let { if (it < 0) value.text.length else it }
    val changes = mutableListOf<Pair<Int, Int>>()
    var offset = first
    val replacement = value.text.substring(first, end).split('\n').joinToString("\n") { line ->
        val remove = if (line.startsWith('\t')) 1 else line.takeWhile { it == ' ' }.length.coerceAtMost(2)
        val delta = if (outdent) -remove else 2
        changes.add(offset to delta)
        offset += line.length + 1
        if (outdent) line.drop(remove) else "  $line"
    }
    fun mapped(position: Int): Int = position + changes.sumOf { (at, delta) ->
        if (position < at) 0 else if (delta > 0) delta else -minOf(-delta, position - at)
    }
    return TextFieldValue(value.text.replaceRange(first, end, replacement), TextRange(mapped(value.selection.start), mapped(value.selection.end)))
}

/** Soft break opportunities exist only in the displayed value, with reversible UTF-16 offsets. */
internal fun wrapLongAsciiRuns(rendered: AnnotatedString, original: String): TransformedText {
    val breaks = BooleanArray(original.length)
    Regex("[A-Za-z0-9]{16,}").findAll(original).forEach { match ->
        for (index in match.range.first until match.range.last) breaks[index] = true
    }
    if (breaks.none { it }) return TransformedText(rendered, OffsetMapping.Identity)
    val forward = IntArray(original.length + 1)
    val backward = ArrayList<Int>(original.length * 2 + 1).apply { add(0) }
    val text = StringBuilder(original.length * 2)
    original.indices.forEach { index ->
        text.append(rendered.text[index])
        backward.add(index + 1)
        if (breaks[index]) { text.append('\u200B'); backward.add(index + 1) }
        forward[index + 1] = text.length
    }
    // Remap each style/annotation once rather than slicing every character through all spans.
    val display = buildAnnotatedString {
        append(text.toString())
        rendered.spanStyles.forEach { addStyle(it.item, forward[it.start], forward[it.end]) }
        rendered.paragraphStyles.forEach { addStyle(it.item, forward[it.start], forward[it.end]) }
        rendered.getStringAnnotations(0, rendered.length).forEach { addStringAnnotation(it.tag, it.item, forward[it.start], forward[it.end]) }
        rendered.getLinkAnnotations(0, rendered.length).forEach { range ->
            when (val link = range.item) {
                is androidx.compose.ui.text.LinkAnnotation.Url -> addLink(link, forward[range.start], forward[range.end])
                is androidx.compose.ui.text.LinkAnnotation.Clickable -> addLink(link, forward[range.start], forward[range.end])
            }
        }
    }
    return TransformedText(display, object : OffsetMapping {
        override fun originalToTransformed(offset: Int): Int = forward[offset.coerceIn(forward.indices)]
        override fun transformedToOriginal(offset: Int): Int = backward[offset.coerceIn(backward.indices)]
    })
}

