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
import com.dspro.android.ui.inlineCodeBg
import com.dspro.android.ui.inlineCodeFg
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

internal fun insertFenceCodeBlock(value: TextFieldValue): TextFieldValue {
    if (value.composition != null) return value
    val start = value.selection.min; val end = value.selection.max
    val before = value.text.substring(0, start); val after = value.text.substring(end)
    val selected = value.text.substring(start, end); val wrap = selected.isNotEmpty()
    val mid = if (!wrap && start > before.lastIndexOf('\n') + 1) "\n" else ""
    val suf = if (!wrap && after.isNotEmpty()) "\n".repeat(2 - after.take(2).takeWhile { it == '\n' }.length) else ""
    val pre = if (!wrap && before.isNotEmpty()) "\n".repeat(2 - before.takeLast(2).takeLastWhile { it == '\n' }.length) else ""
    val ins = if (wrap) "```\n$selected\n```" else "```\n\n```"
    val anchor = before.length + pre.length + mid.length
    return TextFieldValue(before + pre + mid + ins + suf + after, TextRange(anchor + 4 + if (wrap) selected.length else 0))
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
    chromeMetrics: EditorChromeMetrics,
    onImageCapsuleActive: (Boolean) -> Unit = {},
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
    val matches = remember(markdown, query) {
        if (query.isBlank()) emptyList() else document.matches(query)
    }
    var editorFocused by remember(document) { mutableStateOf(false) }
    val wikiLinks = remember(markdown) {
        if (!markdown.contains("[[")) emptyList()
        else Regex("\\[\\[([^\\]]+)\\]\\]").findAll(markdown).map { it.groupValues[1].trim() }.filter { it.isNotEmpty() }.distinct().toList()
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
    val hasMarkdownTable = remember(markdown) { MarkdownSyntaxCore.containsMarkdownTable(markdown) }
    val hasNonImageAttachment = remember(markdown) {
        if (!markdown.contains("(attachment:")) false
        else NoteAttachmentMarkdown.references(markdown).any { !it.image }
    }
    val hasImageBlocks = remember(markdown) {
        if (!markdown.contains("](attachment:")) false
        else NoteBlockDocument.hasImageBlocks(markdown)
    }
    val blockFlowImages = remember(hasImageBlocks, hasMarkdownTable) { hasImageBlocks && !hasMarkdownTable }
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
    var headerBottomInWindow by remember { mutableFloatStateOf(0f) }
    var bottomChromeTopInWindow by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    val capsuleChromePadPx = with(density) { 8.dp.toPx() }
    val imageToolbarNavBottomInWindow = remember(chromeMetrics.navChromeBottomInWindow, headerBottomInWindow) {
        maxOf(chromeMetrics.navChromeBottomInWindow, headerBottomInWindow) + capsuleChromePadPx
    }
    SideEffect { onImageCapsuleActive(imageSelection != null) }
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
                    if (imageSelection == null) return@onGloballyPositioned
                    val topLeft = coords.localToWindow(Offset.Zero)
                    val size = coords.size
                    chromeMetrics.editorViewportInWindow = Rect(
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
                Box(Modifier.onGloballyPositioned {
                    if (imageSelection == null) return@onGloballyPositioned
                    val bottom = it.boundsInWindow().bottom
                    chromeMetrics.assignHeaderBottom(bottom)
                    if (kotlin.math.abs(headerBottomInWindow - bottom) >= 1f) headerBottomInWindow = bottom
                }) {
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
                        editorViewportInWindow = chromeMetrics.editorViewportInWindow,
                        measuredToolbarWidthPx = imageToolbarWidthPx,
                        onImageToolbarOverlay = { imageToolbarOverlay = it },
                        topChromeBottomInWindow = imageToolbarNavBottomInWindow,
                        bottomChromeTopInWindow = bottomChromeTopInWindow,
                        contentScrollOffset = scroll.value,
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
        val scheme = MaterialTheme.colorScheme
        val inline = remember(line, scheme) {
            inlineMarkdown(line, c.primary, inlineCodeBg(scheme), inlineCodeFg(scheme), showSyntax = true).spanStyles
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
                .onGloballyPositioned {
                    if (imageSelection == null) return@onGloballyPositioned
                    val top = it.boundsInWindow().top
                    chromeMetrics.assignBottomChromeTop(top)
                    if (kotlin.math.abs(bottomChromeTopInWindow - top) >= 1f) bottomChromeTopInWindow = top
                }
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
                                    Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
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
                                        EditorTool("</>", "行内代码", activeSpans.any { it.item.background == inlineCodeBg(scheme) }) { format("`", "`") }
                                        EditorTool("```", "代码块") { document.edit(insertFenceCodeBlock(document.value)) }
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
