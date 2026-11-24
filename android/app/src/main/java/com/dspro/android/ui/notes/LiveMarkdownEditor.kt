package com.dspro.android.ui.notes
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.text.*
import android.text.style.*
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.compose.runtime.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.AttachmentImage
import com.dspro.android.data.notes.AttachmentImageFailureCode
import com.dspro.android.data.notes.AttachmentImageLayout
import com.dspro.android.data.notes.ImageLayoutMath
import com.dspro.android.data.notes.NoteAttachmentFiles
import com.dspro.android.ui.LocalImageDecode
import com.dspro.android.ui.LongImageTilePlanner
import com.dspro.android.data.notes.NoteAttachmentMarkdown
import kotlin.math.roundToInt
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontSynthesis
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnNextLayout
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.codeBlockSurface
import com.dspro.android.ui.inlineCodeBg
import com.dspro.android.ui.MarkdownParser
import com.dspro.android.ui.MdBlock
import com.dspro.android.ui.inlineMarkdown
internal const val EditorHorizontalPaddingDp = 20
/** Every UTF-16 source unit stays in the same editable buffer, including separators. */
internal data class LiveBlock(val start: Int, val end: Int)
internal fun liveBlocks(source: String): List<LiveBlock> {
    val result = mutableListOf<LiveBlock>()
    var start = 0
    var offset = 0
    var fence: Pair<Char, Int>? = null
    for (line in source.split('\n')) {
        val end = (offset + line.length + 1).coerceAtMost(source.length)
        val trimmed = line.trimStart()
        val marker = trimmed.firstOrNull()
        if (MarkdownParser.isFence(line)) {
            val count = trimmed.takeWhile { it == marker }.length
            val opened = fence
            if (opened == null) fence = marker!! to count
            else if (opened.first == marker && count >= opened.second && trimmed.drop(count).isBlank()) fence = null
        }
        if (fence == null && line.isBlank()) {
            if (end > start) result.add(LiveBlock(start, end))
            start = end
        }
        offset = end
    }
    if (start < source.length) result.add(LiveBlock(start, source.length))
    if (source.isEmpty() || source.endsWith("\n\n")) result.add(LiveBlock(source.length, source.length))
    return result
}
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun LiveMarkdownBody(
    document: NoteDocument, attachments: List<AttachmentEntity>, files: NoteAttachmentFiles?,
    isEditing: Boolean, focusBody: Boolean, onFocusApplied: () -> Unit, onEditAt: (Int?) -> Unit,
    modifier: Modifier = Modifier, onFocus: (Boolean) -> Unit = {}, suggestion: PaperSuggestion? = null,
    paperInlineAction: PaperInlineAction? = null, onInteraction: () -> Unit = {}, onAcceptSuggestion: (() -> Unit)? = null,
    imageSelection: ImageSpanSelection? = null,
    onImageSelection: (ImageSpanSelection?) -> Unit = {},
    imageToolbar: @Composable (ImageSpanSelection, Modifier) -> Unit = { _, _ -> },
) {
    val overlaySettled = com.dspro.android.ui.LocalOverlayTransitionSettled.current; val c = Dsh.colors
    val isDark = Dsh.dark
    val scheme = MaterialTheme.colorScheme
    val foreground = scheme.onBackground
    val resolver = LocalFontFamilyResolver.current
    val typography = MaterialTheme.typography
    val bodyTypeface = resolver.resolve(typography.bodyLarge.fontFamily).value as Typeface
    val titleTypeface = resolver.resolve(typography.titleLarge.fontFamily, FontWeight.Bold,
        fontSynthesis = FontSynthesis.All).value as Typeface
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var viewing by remember(document) { mutableStateOf<Pair<Int, List<AttachmentEntity>>?>(null) }
    val imageAttachments = remember(attachments) { attachments.filter { it.mime.startsWith("image/") } }
    val scope = rememberCoroutineScope()
    val cache = remember(document) { MarkdownBitmapCache.forEditor() }
    val loading = remember(document) { mutableSetOf<String>() }
    val failureHints = remember(document) { mutableStateMapOf<String, String>() }
    var dimensions by remember(document) { mutableStateOf<Map<String, Pair<Int, Int>>>(emptyMap()) }
    LaunchedEffect(attachments, files) {
        failureHints.clear()
        dimensions = withContext(Dispatchers.IO) {
            if (files == null) emptyMap()
            else attachments.filter { it.mime.startsWith("image/") }.mapNotNull { row ->
                AttachmentImage.probeLogicalSize(files, row)?.let { row.id to it }
            }.toMap()
        }
    }
    val latestInteraction by androidx.compose.runtime.rememberUpdatedState(onInteraction)
    val paperAccent = c.primary.toArgb()
    val paperBackground = MaterialTheme.colorScheme.surfaceContainer.toArgb()
    val requester = remember { BringIntoViewRequester() }
    var native by remember(document) { mutableStateOf<MarkdownInput?>(null) }
    val activate by rememberUpdatedState(onEditAt)
    val latestImageSelection by rememberUpdatedState(onImageSelection)
    var imageChromeLayout by remember { mutableStateOf<ImageChromeLayout?>(null) }
    val tapGestures = Modifier.pointerInput(document, isEditing) {
        detectTapGestures(onTap = { position ->
            if (isEditing) native?.selectImageAt(position.x, position.y)
            else native?.readTap(position.x, position.y, activate,
                { document.edit(TextFieldValue(it, TextRange(it.length)), typing = false) }, System.currentTimeMillis())
        })
    }
    val readSemantics = if (isEditing) {
        tapGestures
    } else {
        tapGestures.semantics { onClick("编辑正文") { activate(null); true } }
    }
    Box(modifier) {
    AndroidView(modifier = Modifier.then(readSemantics).bringIntoViewRequester(requester).fillMaxWidth(), factory = { context -> MarkdownInput(context).apply {
        insidePaperScroll = true
        isNestedScrollingEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        val inset = (EditorHorizontalPaddingDp * resources.displayMetrics.density).roundToInt()
        setPadding(inset, 0, inset, 0)
        sync(document.value)
        native = this
        changed = { next ->
            val previous = document.value
            if (next != previous) {
                latestInteraction()
                showPaperAutomation(null, null, paperAccent, paperBackground)
            }
            val edited = if (previous.text == next.text) next else automaticEdit(previous, next)
            document.edit(edited, typing = edited == next)
        }
    } }, update = { view ->
        if (view.allowsEditing != isEditing) {
            view.allowsEditing = isEditing
            if (!isEditing) view.clearFocus()
        }
        view.isFocusableInTouchMode = isEditing
        view.isFocusable = isEditing
        view.isCursorVisible = isEditing
        view.applyTypography(bodyTypeface, titleTypeface)
        view.updateImageDimensions(dimensions)
        view.imageProvider = { row ->
            cache.get(row.id) ?: run {
                if (row.id !in loading && files != null) {
                    loading.add(row.id)
                    scope.launch {
                        try {
                            val (image, code) = withContext(Dispatchers.IO) {
                                AttachmentImage.decodeBitmap(files, row, 1000)
                            }
                            if (image != null) {
                                cache.put(row.id, image)
                                failureHints.remove(row.id)
                            } else {
                                AttachmentImage.debugDetail(code)?.let { failureHints[row.id] = it }
                            }
                            view.invalidate()
                            view.refresh?.invoke()
                        } finally { loading.remove(row.id) }
                    }
                }
                null
            }
        }
        view.attachmentFailureHints = failureHints
        view.onEditorFocus = onFocus
        view.onEditorKey = onInteraction
        view.onAcceptSuggestion = onAcceptSuggestion
        val textColor = foreground.toArgb()
        if (view.currentTextColor != textColor) view.setTextColor(textColor)
        val hintColor = c.onSurfaceVariant.toArgb()
        if (view.currentHintTextColor != hintColor) view.setHintTextColor(hintColor)
        view.applyCursorAccent(c.primary.toArgb(), c.primary.copy(alpha = 0.30f).toArgb())
        view.documentRevision = document.revision
        view.sync(document.value)
        view.showPaperAutomation(suggestion, paperInlineAction, paperAccent, paperBackground)
        view.attachmentClick = { row ->
            if (files != null && row.mime.startsWith("image/")) {
                val index = imageAttachments.indexOfFirst { it.id == row.id }.coerceAtLeast(0)
                viewing = index to imageAttachments
            }
            else runCatching {
                val file = requireNotNull(files).file(row)
                val uri = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.attachments", file)
                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW).setDataAndType(uri, row.mime).addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.onFailure { android.widget.Toast.makeText(context, "无法打开附件，可从附件菜单导出", android.widget.Toast.LENGTH_LONG).show() }
        }
        view.onImageSpanSelected = { start, source, revision ->
            onImageSelection(ImageSpanSelection(start, source, revision))
        }
        view.onImageSelectionCleared = { latestImageSelection(null) }
        view.onImageChromeLayout = { imageChromeLayout = it }
        view.refresh = { view.decorate(c.accent, inlineCodeBg(scheme), attachments, emptyMap(), isDark, fenceCode = codeBlockSurface(scheme), fenceFade = scheme.onSurfaceVariant.copy(alpha = 0.45f)) }
        view.refresh?.invoke()
    })
    LaunchedEffect(imageSelection, isEditing) {
        if (imageSelection != null) {
            keyboardController?.hide()
            focusManager.clearFocus()
            native?.hideKeyboardForImageEdit()
            if (isEditing) {
                native?.clearFocus()
            }
        }
    }
    LaunchedEffect(imageSelection, document.revision) {
        native?.post { native?.refreshImageChrome() }
    }
    val chrome = imageChromeLayout
    if (imageSelection != null && chrome != null) {
        NoteImageEditorChrome(
            layout = chrome,
            selection = imageSelection,
            document = document,
            onDismiss = { latestImageSelection(null) },
            imageToolbar = imageToolbar,
        )
    }
    }
    LaunchedEffect(native, isEditing, overlaySettled, focusBody) {
        val input = native ?: return@LaunchedEffect
        if (isEditing && overlaySettled && focusBody) {
            input.requestFocus()
            input.post {
                if (input.hasFocus()) context.getSystemService(InputMethodManager::class.java)
                    ?.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
            }
            onFocusApplied()
        }
    }
    val imeBottom = WindowInsets.ime.getBottom(LocalDensity.current)
    val selection = document.value.selection.end
    LaunchedEffect(isEditing, selection, imeBottom > 0) {
        if (isEditing && native?.hasFocus() == true) {
            val input = requireNotNull(native)
            withFrameNanos { }
            val layout = input.layout ?: return@LaunchedEffect
            val line = layout.getLineForOffset(selection.coerceIn(0, input.length()))
            requester.bringIntoView(Rect(0f, (input.totalPaddingTop + layout.getLineTop(line)).toFloat(),
                input.width.toFloat(), (input.totalPaddingTop + layout.getLineBottom(line)).toFloat()))
        }
    }
    if (files != null) viewing?.let { (index, images) ->
        NoteGalleryViewer(files, images, index, onClose = { viewing = null })
    }
}
