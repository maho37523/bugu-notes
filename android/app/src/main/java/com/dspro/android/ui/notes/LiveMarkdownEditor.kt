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

private data class MarkdownRenderStyle(
    val bodyTypeface: Typeface,
    val titleTypeface: Typeface,
    val textColor: Int,
    val isDark: Boolean,
    val width: Int,
    val accent: Color,
    val codeBackground: Color,
    val attachments: List<AttachmentEntity>,
    val imageDimensions: Map<String, Pair<Int, Int>>,
    val failureHints: Map<String, String>,
)
private data class MarkdownRenderSnapshot(val text: String, val style: MarkdownRenderStyle)
private data class CachedSpan(val span: Any, val start: Int, val end: Int)

/** Selection switches these already-rendered variants without parsing source or generating spans. */
private class EditingSpans(private val folded: List<CachedSpan>, private val revealed: List<CachedSpan>) {
    var editing = false
        private set

    fun install(target: Spannable, start: Int, editing: Boolean) {
        this.editing = editing
        for (span in if (editing) revealed else folded) {
            target.setSpan(span.span, start + span.start, start + span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    fun remove(target: Spannable) {
        for (span in if (editing) revealed else folded) target.removeSpan(span.span)
    }

    fun switch(target: Spannable, editing: Boolean) {
        if (this.editing == editing) return
        val start = target.getSpanStart(this)
        if (start < 0) return
        remove(target)
        install(target, start, editing)
    }
}

/** Native selection and IME operate on raw Markdown; spans never rewrite the buffer. */
internal class MarkdownInput(context: Context) : EditText(context) {
    var changed: ((TextFieldValue) -> Unit)? = null
    var updating = false
    private var batchEdits = 0
    var refresh: (() -> Unit)? = null
    var insidePaperScroll = false
    var allowsEditing = true
    var onEditorFocus: ((Boolean) -> Unit)? = null
    var onEditorKey: (() -> Unit)? = null
    var onAcceptSuggestion: (() -> Unit)? = null
    private var tableTouch: TableDisplay? = null
    private var tableMoved = false
    private var tableDragAxis = 0
    private var lastTouchY = 0f
    private var lastTouchX = 0f
    private var selectedImageStart: Int? = null
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var imageAccent = currentTextColor
    private var cursorAccent: Int? = null
    var documentRevision = 0
    var onImageSpanSelected: ((Int, String, Int) -> Unit)? = null
    var onImageSelectionCleared: (() -> Unit)? = null
    var onImageChromeLayout: ((ImageChromeLayout?) -> Unit)? = null
    private val imageToolbarReservePx = dp(52)
    private var lastImageTapTime = 0L
    private var lastImageTapSpan: AttachmentDisplay? = null
    private var tappedAttachment: AttachmentDisplay? = null
    var imageProvider: ((AttachmentEntity) -> Bitmap?)? = null
    var imageDimensions: Map<String, Pair<Int, Int>> = emptyMap()
    var attachmentFailureHints: Map<String, String> = emptyMap()
    var attachmentClick: ((AttachmentEntity) -> Unit)? = null
    private var touchStart = 0f to 0f
    private var touchTime = 0L
    private val displaySpans = mutableListOf<Any>()
    private var rendered: MarkdownRenderSnapshot? = null
    private var sourceCache: String? = null
    private var editsSinceRender = 0
    private val revealedSpans = mutableSetOf<EditingSpans>()
    private fun sourceText() = sourceCache ?: text.toString().also { sourceCache = it }
    private var headingTypeface: Typeface = Typeface.DEFAULT_BOLD
    private val paperPaint = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val paperActionBounds = RectF()
    private var paperActionTouch: PaperInlineAction? = null
    private var ghost: PaperSuggestion? = null
    private var swipeSuggestion: PaperSuggestion? = null
    private var paperAction: PaperInlineAction? = null
    private var paperAccent = currentTextColor
    private var paperBackground = android.graphics.Color.WHITE

    fun showPaperAutomation(suggestion: PaperSuggestion?, action: PaperInlineAction?, accent: Int, background: Int) {
        if (ghost == suggestion && paperAction == action && paperAccent == accent && paperBackground == background) return
        ghost = suggestion
        paperAction = action
        paperAccent = accent
        paperBackground = background
        paperActionBounds.setEmpty()
        invalidate()
    }

    fun applyTypography(body: Typeface, heading: Typeface) {
        if (typeface == body && headingTypeface == heading) return
        typeface = body
        headingTypeface = heading
        setLineSpacing(
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 28f, resources.displayMetrics) - paint.fontSpacing,
            1f,
        )
    }
    init {
        background = null
        gravity = Gravity.TOP or Gravity.START
        includeFontPadding = false
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setHorizontallyScrolling(false)
        isNestedScrollingEnabled = true
        overScrollMode = View.OVER_SCROLL_ALWAYS
        isSingleLine = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f)
        // Add leading to text and blank paragraph lines without scaling attachment heights.
        setLineSpacing(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 28f, resources.displayMetrics) - paint.fontSpacing, 1f)
        letterSpacing = 0.3f / 16.5f
        transformationMethod = TableNewlineTransformation()
        isFocusableInTouchMode = true
        // The format toolbar occupies its own measured row beneath this native scroll viewport.
        setPadding(dp(EditorHorizontalPaddingDp), 0, dp(EditorHorizontalPaddingDp), dp(24))
        hint = "写下你的想法…"
        contentDescription = "笔记正文"
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                sourceCache = null
                editsSinceRender = (editsSinceRender + 1).coerceAtMost(2)
            }
            override fun afterTextChanged(s: Editable?) {
                clearImageSelection()
                publish()
            }
        })
        setOnFocusChangeListener { _, focused ->
            onEditorFocus?.invoke(focused)
            updateEditingSpans()
        }
    }
    fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    fun applyCursorAccent(accent: Int, selection: Int) {
        if (highlightColor != selection) highlightColor = selection
        if (cursorAccent == accent) return
        cursorAccent = accent
        if (Build.VERSION.SDK_INT >= 29) {
            textCursorDrawable = textCursorDrawable?.mutate()?.apply { setTint(accent) }
            textSelectHandle?.mutate()?.apply { setTint(accent) }?.let { setTextSelectHandle(it) }
            textSelectHandleLeft?.mutate()?.apply { setTint(accent) }?.let { setTextSelectHandleLeft(it) }
            textSelectHandleRight?.mutate()?.apply { setTint(accent) }?.let { setTextSelectHandleRight(it) }
        }
    }

    fun finishComposition() {
        val buffer = text ?: return
        if (BaseInputConnection.getComposingSpanStart(buffer) < 0) return
        BaseInputConnection.removeComposingSpans(buffer)
        publish()
        refresh?.invoke()
        context.getSystemService(InputMethodManager::class.java)?.restartInput(this)
    }

    private fun publish() {
        if (updating || batchEdits > 0) return
        val buffer = text ?: return
        normalizeAttachmentSelection(buffer)
        val start = BaseInputConnection.getComposingSpanStart(buffer)
        val end = BaseInputConnection.getComposingSpanEnd(buffer)
        changed?.invoke(TextFieldValue(sourceText(),
            TextRange(selectionStart.coerceIn(0, buffer.length), selectionEnd.coerceIn(0, buffer.length)),
            if (start >= 0 && end >= start) TextRange(start, end) else null))
    }

    private fun attachmentBoundary(buffer: Spanned, offset: Int, towardEnd: Boolean?): Int {
        val span = buffer.getSpans(offset, offset, AttachmentDisplay::class.java).firstOrNull {
            buffer.getSpanStart(it) < offset && offset < buffer.getSpanEnd(it)
        } ?: return offset
        val start = buffer.getSpanStart(span)
        val end = buffer.getSpanEnd(span)
        return if (towardEnd ?: (end - offset < offset - start)) end else start
    }

    private fun attachmentSelection(buffer: Editable, start: Int, end: Int): TextRange {
        if (start !in 0..buffer.length || end !in 0..buffer.length || BaseInputConnection.getComposingSpanStart(buffer) >= 0) {
            return TextRange(start, end)
        }
        return TextRange(
            attachmentBoundary(buffer, start, if (start == end) null else start > end),
            attachmentBoundary(buffer, end, if (start == end) null else end > start),
        )
    }

    private fun normalizeAttachmentSelection(buffer: Editable) {
        if (selectionStart < 0 || selectionEnd < 0) return
        val selected = attachmentSelection(buffer, selectionStart, selectionEnd)
        if (selected.start == selectionStart && selected.end == selectionEnd) return
        updating = true
        try { setSelection(selected.start, selected.end) } finally { updating = false }
    }
    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        // EditText can invoke this during construction, before its buffer is ready.
        if (selStart >= 0 && selEnd >= 0) {
            if (selectedImageStart != null) suppressTextCursor()
            publish()
            updateEditingSpans()
        }
    }
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        if (ghost != null) { ghost = null; invalidate() }
        onEditorKey?.invoke()
        batchEdits++
        try { return super.onKeyDown(keyCode, event) }
        finally {
            batchEdits--
            publish()
            if (batchEdits == 0 && editsSinceRender != 0) refresh?.invoke() else updateEditingSpans()
        }
    }
    override fun onCreateInputConnection(outAttrs: android.view.inputmethod.EditorInfo): android.view.inputmethod.InputConnection? {
        val connection = super.onCreateInputConnection(outAttrs) ?: return null
        return object : android.view.inputmethod.InputConnectionWrapper(connection, false) {
            override fun beginBatchEdit(): Boolean { batchEdits++; return super.beginBatchEdit() }
            override fun endBatchEdit(): Boolean {
                val result = super.endBatchEdit()
                batchEdits = (batchEdits - 1).coerceAtLeast(0)
                publish(); if (batchEdits == 0) refresh?.invoke()
                return result
            }
            override fun finishComposingText(): Boolean { val result = super.finishComposingText(); publish(); refresh?.invoke(); return result }
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                batchEdits++
                try { return super.commitText(text, newCursorPosition) }
                finally { batchEdits--; publish(); if (batchEdits == 0) refresh?.invoke() }
            }
            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                batchEdits++
                try { return super.setComposingText(text, newCursorPosition) }
                finally { batchEdits--; publish() }
            }
            override fun setSelection(start: Int, end: Int): Boolean {
                val buffer = this@MarkdownInput.text ?: return super.setSelection(start, end)
                if (start < 0 || end < 0) return super.setSelection(start, end)
                val selected = attachmentSelection(buffer, start, end)
                return super.setSelection(selected.start, selected.end)
            }
            override fun setComposingRegion(start: Int, end: Int): Boolean {
                val buffer = this@MarkdownInput.text
                val left = minOf(start, end)
                val right = maxOf(start, end)
                if (buffer != null && left >= 0 && right <= buffer.length &&
                    buffer.getSpans(left, right, AttachmentDisplay::class.java).any {
                        buffer.getSpanStart(it) < right && buffer.getSpanEnd(it) > left
                    }) return false
                return super.setComposingRegion(start, end)
            }
            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean =
                deleteAroundAttachment(beforeLength, afterLength, false)
                    ?: super.deleteSurroundingText(beforeLength, afterLength)

            override fun deleteSurroundingTextInCodePoints(beforeLength: Int, afterLength: Int): Boolean =
                deleteAroundAttachment(beforeLength, afterLength, true)
                    ?: super.deleteSurroundingTextInCodePoints(beforeLength, afterLength)

            private fun deleteAroundAttachment(before: Int, after: Int, codePoints: Boolean): Boolean? {
                val buffer = this@MarkdownInput.text ?: return null
                val start = minOf(selectionStart, selectionEnd)
                val end = maxOf(selectionStart, selectionEnd)
                if (start < 0 || before < 0 || after < 0 || BaseInputConnection.getComposingSpanStart(buffer) >= 0) return null
                val left = if (codePoints) Character.offsetByCodePoints(buffer, start, -before.coerceAtMost(Character.codePointCount(buffer, 0, start)))
                    else (start - before).coerceAtLeast(0)
                val right = if (codePoints) Character.offsetByCodePoints(buffer, end, after.coerceAtMost(Character.codePointCount(buffer, end, buffer.length)))
                    else end + after.coerceAtMost(buffer.length - end)
                val first = attachmentBoundary(buffer, left, false)
                val last = attachmentBoundary(buffer, right, true)
                if (first == left && last == right) return null
                batchEdits++
                try { return super.deleteSurroundingText(start - first, last - end) }
                finally { batchEdits--; publish(); if (batchEdits == 0) refresh?.invoke() }
            }
        }
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) refresh?.invoke()
    }
    private fun clearImageSelection() {
        if (selectedImageStart == null) return
        selectedImageStart = null
        restoreTextCursor()
        onImageSelectionCleared?.invoke()
        onImageChromeLayout?.invoke(null)
        invalidate()
    }

    fun refreshImageChrome() = reportImageChrome()

    private fun reportImageChrome() {
        val span = selectedImage()
        if (span == null) {
            onImageChromeLayout?.invoke(null)
            return
        }
        val bounds = imageBounds(span) ?: return
        val inner = (width - compoundPaddingLeft - compoundPaddingRight).toFloat().coerceAtLeast(1f)
        onImageChromeLayout?.invoke(
            ImageChromeLayout(
                imageLeft = bounds.left - scrollX,
                imageTop = bounds.top - scrollY,
                imageRight = bounds.right - scrollX,
                imageBottom = bounds.bottom - scrollY,
                containerWidth = inner,
            ),
        )
    }

    override fun onScrollChanged(horiz: Int, vert: Int, oldHoriz: Int, oldVert: Int) {
        super.onScrollChanged(horiz, vert, oldHoriz, oldVert)
        if (selectedImageStart != null) reportImageChrome()
    }

    private fun suppressTextCursor() {
        isCursorVisible = false
    }

    private fun restoreTextCursor() {
        if (allowsEditing && selectedImageStart == null) isCursorVisible = true
    }

    private fun focusImageSelection(span: AttachmentDisplay) {
        val buffer = text ?: return
        val at = buffer.getSpanStart(span)
        if (at < 0) return
        selectedImageStart = at
        updating = true
        try {
            setSelection(at, at)
        } finally {
            updating = false
        }
        hideKeyboardForImageEdit()
        suppressTextCursor()
        val end = buffer.getSpanEnd(span)
        onImageSpanSelected?.invoke(at, buffer.substring(at, end), documentRevision)
        requestLayout()
        post { reportImageChrome(); invalidate() }
    }

    fun selectImageAt(x: Float, y: Float): Boolean {
        val span = attachmentAt(x, y) ?: return false
        if (!span.canResize) return false
        focusImageSelection(span)
        return true
    }

    private fun handleImageTap(span: AttachmentDisplay, eventTime: Long): Boolean {
        if (!span.canResize) return false
        val doubleTap = lastImageTapSpan === span && eventTime - lastImageTapTime in 1..320
        lastImageTapSpan = span
        lastImageTapTime = eventTime
        if (doubleTap) {
            val row = span.row ?: return true
            attachmentClick?.invoke(row)
            lastImageTapTime = 0L
            lastImageTapSpan = null
            return true
        }
        focusImageSelection(span)
        return true
    }

    fun dismissImageSelection() {
        clearImageSelection()
    }

    fun hideKeyboardForImageEdit() {
        context.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(windowToken, 0)
        suppressTextCursor()
    }

    private fun selectedImage(): AttachmentDisplay? {
        val at = selectedImageStart ?: return null
        return text.getSpans(at, at, AttachmentDisplay::class.java)
            .firstOrNull { text.getSpanStart(it) == at && it.canResize }
    }

    private fun imageBounds(span: AttachmentDisplay, percent: Int = span.percent): RectF? {
        val layout = layout ?: return null
        val offset = text.getSpanStart(span)
        if (offset < 0) return null
        val line = layout.getLineForOffset(offset)
        val left = totalPaddingLeft + layout.getLineLeft(line)
        val top = (totalPaddingTop + layout.getLineBaseline(line) - span.height).toFloat()
        return span.imageBounds(left, top, percent)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (ghost != null || paperAction != null) drawPaperAutomation(canvas)
        val span = selectedImage() ?: return
        val bounds = imageBounds(span) ?: return
        val checkpoint = canvas.save()
        canvas.clipRect(
            (scrollX + compoundPaddingLeft).toFloat(), scrollY.toFloat(),
            (scrollX + width - compoundPaddingRight).toFloat(), (scrollY + height).toFloat(),
        )
        handlePaint.color = imageAccent
        handlePaint.style = Paint.Style.STROKE
        handlePaint.strokeWidth = dp(2).toFloat()
        canvas.drawRoundRect(bounds, dp(6).toFloat(), dp(6).toFloat(), handlePaint)
        canvas.restoreToCount(checkpoint)
    }

    private fun drawPaperAutomation(canvas: Canvas) {
        val layout = layout ?: return
        val buffer = text ?: return
        val clipRight = (scrollX + width - compoundPaddingRight).toFloat()
        val clipLeft = (scrollX + compoundPaddingLeft).toFloat()
        val checkpoint = canvas.save()
        canvas.clipRect(clipLeft, scrollY.toFloat(), clipRight, (scrollY + height).toFloat())
        paperPaint.set(paint)
        paperPaint.textSize = paint.textSize * 0.78f
        paperActionBounds.setEmpty()
        val action = paperAction
        if (action != null && action.offset in 0..buffer.length) {
            val line = layout.getLineForOffset(action.offset)
            val baseline = (totalPaddingTop + layout.getLineBaseline(line)).toFloat()
            val right = clipRight - dp(2)
            val left = right - paperPaint.measureText(action.label) - dp(12)
            if (left > totalPaddingLeft + layout.getLineRight(line) + dp(5) && baseline in scrollY.toFloat()..(scrollY + height).toFloat()) {
                paperActionBounds.set(left, baseline - dp(16), right, baseline + dp(5))
                paperPaint.color = paperBackground
                canvas.drawRoundRect(paperActionBounds, dp(10).toFloat(), dp(10).toFloat(), paperPaint)
                paperPaint.color = paperAccent
                canvas.drawText(action.label, left + dp(6), baseline, paperPaint)
            }
        }
        val suggestion = ghost
        if (suggestion != null && isFocused && sourceText() == suggestion.snapshot.text && selectionStart == suggestion.snapshot.selection.start &&
            selectionEnd == selectionStart && (selectionStart == buffer.length || buffer[selectionStart] == '\n') &&
            BaseInputConnection.getComposingSpanStart(buffer) < 0) {
            val line = layout.getLineForOffset(selectionStart)
            val baseline = (totalPaddingTop + layout.getLineBaseline(line)).toFloat()
            val x = totalPaddingLeft + layout.getPrimaryHorizontal(selectionStart)
            val right = if (!paperActionBounds.isEmpty && baseline in paperActionBounds.top..paperActionBounds.bottom) paperActionBounds.left else clipRight
            if (x < right - dp(10)) {
                paperPaint.set(paint)
                val caption = "\u2009" + suggestion.text.replace("\n", " ↵ ")
                val marker = " ⇥"
                paperPaint.textSize = paint.textSize * 0.65f
                val markerWidth = paperPaint.measureText(marker)
                paperPaint.textSize = paint.textSize
                paperPaint.color = suggestion.ink.toArgb()
                val visible = android.text.TextUtils.ellipsize(caption, paperPaint,
                    (right - x - markerWidth).coerceAtLeast(0f), android.text.TextUtils.TruncateAt.END)
                if (visible.isNotEmpty()) {
                    canvas.drawText(visible, 0, visible.length, x, baseline, paperPaint)
                    val markerX = x + paperPaint.measureText(visible, 0, visible.length)
                    paperPaint.textSize = paint.textSize * 0.65f
                    paperPaint.alpha = (paperPaint.alpha * 0.65f).toInt()
                    canvas.drawText(marker, markerX, baseline, paperPaint)
                }
            }
        }
        canvas.restoreToCount(checkpoint)
    }

    private fun handlePaperAction(event: android.view.MotionEvent): Boolean {
        val hit = paperActionBounds.contains(event.x + scrollX, event.y + scrollY)
        when (event.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                if (!hit) return false
                paperActionTouch = paperAction
            }
            android.view.MotionEvent.ACTION_MOVE -> if (!hit) paperActionTouch = null
            android.view.MotionEvent.ACTION_UP -> {
                val action = paperActionTouch
                paperActionTouch = null
                if (action != null && action == paperAction && hit) {
                    action.click()
                    return true
                }
            }
            android.view.MotionEvent.ACTION_CANCEL -> paperActionTouch = null
        }
        return paperActionTouch != null
    }

    private fun attachmentAt(x: Float, y: Float): AttachmentDisplay? {
        val layout = layout ?: return null
        val lx = x - totalPaddingLeft + scrollX
        val ly = y - totalPaddingTop + scrollY
        if (ly < 0 || ly >= layout.height) return null
        val line = layout.getLineForVertical(ly.toInt())
        if (lx < layout.getLineLeft(line) || lx >= layout.getLineRight(line)) return null
        return text.getSpans(layout.getLineStart(line), layout.getLineEnd(line), AttachmentDisplay::class.java)
            .firstOrNull { span ->
                layout.getLineForOffset(text.getSpanStart(span)) == line &&
                    ly >= layout.getLineBaseline(line) - span.height && ly < layout.getLineBaseline(line) &&
                    (!span.canResize || imageBounds(span)?.let { bounds ->
                        val touchWidth = maxOf(bounds.width(), dp(40).toFloat())
                        x + scrollX in bounds.left..(bounds.left + touchWidth)
                    } == true)
            }
    }

    override fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (!allowsEditing) {
            info.className = android.widget.TextView::class.java.name
            info.isEditable = false
            info.removeAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT)
        }
    }

    fun readTap(x: Float, y: Float, edit: (Int) -> Unit, eventTime: Long = 0L) {
        val attachment = attachmentAt(x, y)
        if (attachment != null && attachment.canResize) {
            handleImageTap(attachment, eventTime)
            return
        }
        val row = attachment?.row
        if (row != null) {
            attachmentClick?.invoke(row)
        } else {
            clearImageSelection()
            edit(getOffsetForPosition(x, y).coerceIn(0, text.length))
        }
    }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (!allowsEditing) return false
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) swipeSuggestion = null
        if (handlePaperAction(event)) return true
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            touchStart = event.x to event.y; touchTime = event.eventTime
            val at = getOffsetForPosition(event.x, event.y)
            tableTouch = text.getSpans((at - 1).coerceAtLeast(0), (at + 1).coerceAtMost(text.length), TableDisplay::class.java).firstOrNull()
            tableMoved = false; tableDragAxis = 0; lastTouchX = event.x; lastTouchY = event.y
            tappedAttachment = attachmentAt(event.x, event.y)
            if (tableTouch == null && tappedAttachment == null && isFocused) swipeSuggestion = ghost
            if (tappedAttachment?.let { text.getSpanStart(it) } != selectedImageStart) clearImageSelection()
        }
        if (handleGhostSwipe(event)) return true
        if (event.actionMasked == android.view.MotionEvent.ACTION_POINTER_DOWN ||
            (event.actionMasked == android.view.MotionEvent.ACTION_MOVE &&
                (kotlin.math.abs(event.x - touchStart.first) >= dp(8) || kotlin.math.abs(event.y - touchStart.second) >= dp(8)))) {
            tappedAttachment = null
        }
        tableTouch?.let { table ->
            if (event.actionMasked == android.view.MotionEvent.ACTION_MOVE) {
                val dx = kotlin.math.abs(event.x - touchStart.first); val dy = kotlin.math.abs(event.y - touchStart.second)
                if (tableDragAxis == 0 && maxOf(dx, dy) > dp(8)) tableDragAxis = if (dx > dy * 1.5f) 1 else if (dy > dx * 1.5f) 2 else 0
                if (tableDragAxis == 2 && insidePaperScroll) {
                    tableTouch = null
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return false
                }
                if (tableDragAxis != 0) {
                    tableMoved = true
                    if (tableDragAxis == 1) table.pan(lastTouchX - event.x)
                    else {
                        val maximum = ((layout?.height ?: 0) + totalPaddingTop + totalPaddingBottom - height).coerceAtLeast(0)
                        scrollTo(0, (scrollY + (lastTouchY - event.y).toInt()).coerceIn(0, maximum))
                    }
                    lastTouchX = event.x; lastTouchY = event.y
                    parent?.requestDisallowInterceptTouchEvent(true); invalidate(); return true
                }
            }
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) {
                tableTouch = null
                if (tableMoved) return true
                // A tap reveals exact table source; subsequent drags use the native selection handles.
                val down = android.view.MotionEvent.obtain(event.downTime, event.downTime, android.view.MotionEvent.ACTION_DOWN, touchStart.first, touchStart.second, 0)
                super.onTouchEvent(down); down.recycle()
                return super.onTouchEvent(event)
            }
            if (event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) { tableTouch = null; return true }
            if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) return true
        }
        if (event.actionMasked == android.view.MotionEvent.ACTION_UP && event.eventTime - touchTime < 250 &&
            kotlin.math.abs(event.x - touchStart.first) < dp(8) && kotlin.math.abs(event.y - touchStart.second) < dp(8) &&
            tappedAttachment != null && attachmentAt(event.x, event.y) === tappedAttachment) {
            val cancel = android.view.MotionEvent.obtain(event).apply { action = android.view.MotionEvent.ACTION_CANCEL }
            super.onTouchEvent(cancel)
            cancel.recycle()
            if (handleImageTap(tappedAttachment!!, event.eventTime)) return true
            performClick()
            return true
        }
        if (event.actionMasked == android.view.MotionEvent.ACTION_UP || event.actionMasked == android.view.MotionEvent.ACTION_CANCEL) tappedAttachment = null
        return super.onTouchEvent(event)
    }

    private fun handleGhostSwipe(event: android.view.MotionEvent): Boolean {
        val suggestion = swipeSuggestion ?: return false
        val dx = event.x - touchStart.first
        val dy = kotlin.math.abs(event.y - touchStart.second)
        val duration = event.eventTime - touchTime
        if (event.actionMasked == android.view.MotionEvent.ACTION_POINTER_DOWN ||
            event.actionMasked == android.view.MotionEvent.ACTION_CANCEL ||
            dy > dp(22) || dx < -dp(8) || duration > 450 || suggestion != ghost) {
            swipeSuggestion = null
            return false
        }
        if (event.actionMasked == android.view.MotionEvent.ACTION_MOVE && dx > dp(16) && dx > dy * 2) {
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (event.actionMasked != android.view.MotionEvent.ACTION_UP) return false
        swipeSuggestion = null
        val accept = onAcceptSuggestion ?: return false
        if (dx < dp(54) || dx < dy * 2 || selectionStart != suggestion.snapshot.selection.start ||
            selectionEnd != selectionStart || sourceText() != suggestion.snapshot.text) return false
        val cancel = android.view.MotionEvent.obtain(event).apply { action = android.view.MotionEvent.ACTION_CANCEL }
        try { super.onTouchEvent(cancel) } finally { cancel.recycle() }
        accept()
        return true
    }
    override fun performClick(): Boolean {
        tappedAttachment?.let {
            tappedAttachment = null
            if (it.canResize) return true
            val row = it.row
            if (row != null) {
                attachmentClick?.invoke(row)
            } else {
                android.widget.Toast.makeText(context, "附件副本不存在", android.widget.Toast.LENGTH_SHORT).show()
            }
            super.performClick()
            return true
        }
        return super.performClick()
    }
    fun sync(value: TextFieldValue) {
        updating = true
        try {
            val previous = sourceText()
            if (previous != value.text) {
                var prefix = 0
                while (prefix < minOf(previous.length, value.text.length) && previous[prefix] == value.text[prefix]) prefix++
                if (prefix > 0 && prefix < previous.length && previous[prefix - 1].isHighSurrogate() && previous[prefix].isLowSurrogate()) prefix--
                var suffix = 0
                while (suffix < minOf(previous.length, value.text.length) - prefix && previous[previous.lastIndex - suffix] == value.text[value.text.lastIndex - suffix]) suffix++
                val tail = previous.length - suffix
                if (suffix > 0 && tail > 0 && previous[tail - 1].isHighSurrogate() && previous[tail].isLowSurrogate()) suffix--
                text.replace(prefix, previous.length - suffix, value.text, prefix, value.text.length - suffix)
                sourceCache = value.text
            }
            if (selectionStart != value.selection.start || selectionEnd != value.selection.end)
                setSelection(value.selection.start, value.selection.end)
        } finally { updating = false }
        updateEditingSpans()
    }

    private fun updateEditingSpans() {
        if (updating || batchEdits > 0 || rendered == null || editsSinceRender != 0) return
        val buffer = text ?: return
        if (BaseInputConnection.getComposingSpanStart(buffer) >= 0 || sourceText() != rendered?.text) return
        val start = minOf(selectionStart, selectionEnd).coerceAtLeast(0)
        val end = maxOf(selectionStart, selectionEnd).coerceAtLeast(0)
        val next = if (hasFocus()) {
            buffer.getSpans((start - 1).coerceAtLeast(0), (end + 1).coerceAtMost(buffer.length), EditingSpans::class.java)
                .filterTo(mutableSetOf()) { buffer.getSpanStart(it) <= end && buffer.getSpanEnd(it) >= start }
        } else emptySet()
        if (revealedSpans == next) return
        for (group in revealedSpans) if (group !in next) group.switch(buffer, false)
        for (group in next) group.switch(buffer, true)
        revealedSpans.clear()
        revealedSpans.addAll(next)
    }

    fun updateImageDimensions(dimensions: Map<String, Pair<Int, Int>>) {
        if (imageDimensions == dimensions) return
        val oldLayout = layout
        if (oldLayout != null && scrollY > 0) {
            val line = oldLayout.getLineForVertical(scrollY)
            val offset = oldLayout.getLineStart(line)
            val inset = scrollY - oldLayout.getLineTop(line)
            val source = text.toString()
            doOnNextLayout {
                if (text.toString() == source) layout?.let { current ->
                    val top = current.getLineTop(current.getLineForOffset(offset))
                    scrollTo(scrollX, top + inset)
                }
            }
        }
        imageDimensions = dimensions
    }
    fun decorate(
        accent: Color,
        code: Color,
        attachments: List<AttachmentEntity>,
        bitmaps: Map<String, Bitmap>,
        isDark: Boolean = false,
    ) {
        val buffer = text ?: return
        // Spans during a composing transaction can cause OEM IMEs to restart composition.
        if (BaseInputConnection.getComposingSpanStart(buffer) >= 0) return
        val style = MarkdownRenderStyle(
            typeface, headingTypeface, currentTextColor, isDark, width, accent, code, attachments,
            imageDimensions, attachmentFailureHints,
        )
        val snapshot = MarkdownRenderSnapshot(sourceText(), style)
        if (snapshot == rendered && editsSinceRender == 0) {
            updateEditingSpans()
            return
        }
        rebuildMarkdown(buffer, snapshot, bitmaps)
    }

    private fun rebuildMarkdown(buffer: Editable, snapshot: MarkdownRenderSnapshot, bitmaps: Map<String, Bitmap>) {
        val source = snapshot.text
        val style = snapshot.style
        val accent = style.accent
        val code = style.codeBackground
        imageAccent = accent.toArgb()
        val selection = TextRange(selectionStart.coerceAtLeast(0), selectionEnd.coerceAtLeast(0))
        val focused = hasFocus()
        val previous = rendered?.text
        val groups = buffer.getSpans(0, buffer.length, EditingSpans::class.java)
        // Android's Editable moves unaffected spans with inserted/deleted source units. Only
        // re-style changed lines; avoid rebuilding a long note per key.
        val dirty = mutableListOf<LiveBlock>()
        fun addDirty(start: Int, end: Int) {
            var a = source.lastIndexOf('\n', (start.coerceIn(0, source.length) - 1).coerceAtLeast(-1)) + 1
            if (a > 0) a = source.lastIndexOf('\n', a - 2) + 1
            var b = source.indexOf('\n', end.coerceIn(0, source.length)).let { if (it < 0) source.length else it }
            if (b < source.length) b = source.indexOf('\n', b + 1).let { if (it < 0) source.length else it }
            dirty.add(LiveBlock(a, b))
        }
        fun touches(start: Int, end: Int) = dirty.any { start <= it.end && end >= it.start }
        // Multiple mutations can remove spans even if the source returns to its previous value.
        if (previous == null || previous == source || editsSinceRender > 1 || style != rendered?.style) {
            dirty.add(LiveBlock(0, source.length))
        }
        else {
            var prefix = 0
            while (prefix < minOf(previous.length, source.length) && previous[prefix] == source[prefix]) prefix++
            var suffix = 0
            while (suffix < minOf(previous.length, source.length) - prefix && previous[previous.lastIndex - suffix] == source[source.lastIndex - suffix]) suffix++
            if (previous != source) {
                addDirty(prefix, source.length - suffix)
                fun changedLines(text: String, at: Int, until: Int): String {
                    val a = text.lastIndexOf('\n', at - 1) + 1
                    val b = text.indexOf('\n', until.coerceAtMost(text.length)).let { if (it < 0) text.length else it }
                    return text.substring(a, b)
                }
                // A changed fence can alter the meaning of every later line.
                if (changedLines(previous, prefix, previous.length - suffix).lineSequence().any(MarkdownParser::isFence) ||
                    changedLines(source, prefix, source.length - suffix).lineSequence().any(MarkdownParser::isFence)) {
                    dirty.clear(); dirty.add(LiveBlock(0, source.length))
                }
            }
            // Tables and setext markers retain their source range in both variants.
            val originalDirty = dirty.toList()
            for (group in groups) {
                val a = buffer.getSpanStart(group)
                val b = buffer.getSpanEnd(group)
                if (a >= 0 && source.indexOf('\n', a) in a until b &&
                    originalDirty.any { a <= it.end && b >= it.start }) addDirty(a, b)
            }
        }
        // Build an idle full layout off-view, then install once. Adding thousands of metric
        // spans to an attached Editable separately otherwise causes thousands of reflows.
        val staged = !focused && dirty.any { it.start == 0 && it.end == source.length }
        val target: Spannable = if (staged) SpannableStringBuilder(source) else buffer
        val attachmentsById = style.attachments.associateBy { it.id }
        updating = true
        try {
            if (staged) {
                displaySpans.clear()
                revealedSpans.clear()
            } else {
                displaySpans.removeAll { value ->
                    val a = buffer.getSpanStart(value); val b = buffer.getSpanEnd(value)
                    if (a < 0 || touches(a, b)) { buffer.removeSpan(value); true } else false
                }
                for (group in groups) {
                    val a = buffer.getSpanStart(group)
                    val b = buffer.getSpanEnd(group)
                    if (a < 0 || touches(a, b)) {
                        group.remove(buffer)
                        buffer.removeSpan(group)
                        revealedSpans.remove(group)
                    }
                }
                revealedSpans.removeAll { buffer.getSpanStart(it) < 0 }
            }
            fun variants(start: Int, end: Int, build: (Boolean, (Any, Int, Int) -> Unit) -> Unit) {
                if (start >= end || !touches(start, end)) return
                fun make(hidden: Boolean) = buildList {
                    build(hidden) { span, a, b -> if (a < b) add(CachedSpan(span, a - start, b - start)) }
                }
                val folded = make(true)
                val revealed = make(false)
                if (folded.isEmpty() && revealed.isEmpty()) return
                val group = EditingSpans(folded, revealed)
                val active = focused && selection.max >= start && selection.min <= end
                target.setSpan(group, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                group.install(target, start, active)
                if (active) revealedSpans.add(group)
            }
            fun span(value: Any, start: Int, end: Int) {
                if (start < end && touches(start, end)) { target.setSpan(value, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE); displaySpans.add(value) }
            }
            var fenced: Pair<Char, Int>? = null
            var offset = 0
            val lines = source.split('\n')
            var index = 0
            while (index < lines.size) {
                val line = lines[index]
                val end = offset + line.length
                val fence = MarkdownParser.isFence(line)
                val opened = fenced
                var closing = false
                if (fence) {
                    val trimmed = line.trimStart(); val marker = trimmed.first(); val count = trimmed.takeWhile { it == marker }.length
                    closing = opened != null && opened.first == marker && count >= opened.second && trimmed.drop(count).isBlank()
                    if (opened == null) fenced = marker to count else if (closing) fenced = null
                }
                if (!touches(offset, end)) { offset = end + 1; index++; continue }
                if (opened != null || fence || MarkdownParser.isIndentedCode(line)) {
                    span(TypefaceSpan("monospace"), offset, end)
                    span(BackgroundColorSpan(code.toArgb()), offset, end)
                    if (fence && (opened == null || closing)) variants(offset, end) { hidden, add ->
                        if (hidden) add(HiddenSyntax(), offset, end)
                    }
                } else {
                    // A table is drawn as a grid while idle; selecting it exposes its exact source.
                    val table = if (index + 1 < lines.size && Regex("^[ |:\t-]+$").matches(lines[index + 1]) && '|' in lines[index + 1]) MarkdownParser.blocks(lines.drop(index).takeWhile { it.isNotBlank() && '|' in it }.joinToString("\n")).firstOrNull() as? MdBlock.Table else null
                    if (table != null) {
                        var count = 2
                        while (index + count < lines.size && lines[index + count].isNotBlank() && '|' in lines[index + count]) count++
                        val tableEnd = offset + lines.subList(index, index + count).sumOf { it.length + 1 } - 1
                        variants(offset, tableEnd) { hidden, add ->
                            val tableSpan = if (hidden)
                                TableDisplay(table, (width - paddingLeft - paddingRight).coerceAtLeast(dp(100)), accent.toArgb(), dp(8))
                            else TypefaceSpan("monospace")
                            add(tableSpan, offset, tableEnd)
                        }
                        offset = (tableEnd + 1).coerceAtMost(source.length); index += count; continue
                    }
                    val heading = MarkdownParser.headingLevel(line)
                    val prefix = heading?.let { Regex("^ {0,3}#{1,6}\\s+").find(line)!!.value.length }
                        ?: MarkdownParser.quotePrefix(line) ?: 0
                    val cards = NoteAttachmentMarkdown.inlineReferences(line.drop(prefix))
                    val contentStart = offset + prefix
                    fun styleOutsideCards(start: Int, end: Int, add: (Any, Int, Int) -> Unit, create: () -> Any) {
                        var from = start
                        for (card in cards) {
                            val cardStart = contentStart + card.start
                            val cardEnd = contentStart + card.end
                            if (cardEnd <= from || cardStart >= end) continue
                            if (cardStart > from) add(create(), from, cardStart)
                            from = cardEnd
                        }
                        if (from < end) add(create(), from, end)
                    }
                    if (heading != null) {
                        styleOutsideCards(contentStart, end, ::span) { NativeHeadingSpan(headingTypeface, heading) }
                    }
                    if (cards.isEmpty() && MarkdownParser.quotePrefix(line) != null) span(QuoteSpan(accent.toArgb()), offset, end)

                    val inlineSource = line.drop(prefix)
                    val folded = inlineMarkdown(inlineSource, accent, code, showSyntax = true, hideMarkers = true)
                    val revealed = if (folded.text != inlineSource)
                        inlineMarkdown(inlineSource, accent, code, showSyntax = true) else folded
                    fun inlineSpans(inline: androidx.compose.ui.text.AnnotatedString, add: (Any, Int, Int) -> Unit) {
                        inline.spanStyles.forEach { range ->
                            val start = contentStart + range.start
                            val finish = contentStart + range.end
                            val style = range.item
                            if (style.fontWeight == FontWeight.Bold) styleOutsideCards(start, finish, add) { StyleSpan(Typeface.BOLD) }
                            if (style.fontStyle == FontStyle.Italic) styleOutsideCards(start, finish, add) { StyleSpan(Typeface.ITALIC) }
                            if (style.fontFamily == FontFamily.Monospace) styleOutsideCards(start, finish, add) { TypefaceSpan("monospace") }
                            if (style.background != Color.Unspecified) styleOutsideCards(start, finish, add) { BackgroundColorSpan(style.background.toArgb()) }
                            if (style.color != Color.Unspecified) styleOutsideCards(start, finish, add) { ForegroundColorSpan(style.color.toArgb()) }
                            if (style.textDecoration == TextDecoration.LineThrough) styleOutsideCards(start, finish, add) { StrikethroughSpan() }
                            if (style.textDecoration == TextDecoration.Underline) styleOutsideCards(start, finish, add) { UnderlineSpan() }
                        }
                    }
                    val sharedInline = folded.spanStyles == revealed.spanStyles
                    if (sharedInline) inlineSpans(folded, ::span)
                    variants(offset, end) { hidden, add ->
                        if (!sharedInline) inlineSpans(if (hidden) folded else revealed, add)
                        if (hidden) {
                            if (prefix > 0) add(HiddenSyntax(), offset, contentStart)
                            val bullet = MarkdownParser.unorderedPrefix(line)
                            if (bullet != null) {
                                val marker = line.indexOfFirst { it !in " \t" }
                                add(GlyphDisplay("•"), offset + marker, offset + marker + 1)
                                val task = Regex("^\\[([ xX])]\\s+").find(line.drop(bullet))
                                if (task != null) add(GlyphDisplay(if (task.groupValues[1].isBlank()) "☐" else "☑"), offset + bullet, offset + bullet + 3)
                            }
                            folded.text.forEachIndexed { at, char ->
                                if (char == '\u200B' && line.getOrNull(prefix + at) != '\u200B' && cards.none { at in it.start until it.end }) {
                                    add(HiddenSyntax(), contentStart + at, contentStart + at + 1)
                                }
                            }
                            if (Regex("^ {0,3}(?:(?:\\*[ \\t]*){3,}|(?:-[ \\t]*){3,}|(?:_[ \\t]*){3,})$").matches(line)) {
                                add(RuleDisplay((width - paddingLeft - paddingRight).coerceAtLeast(dp(100)), accent.toArgb()), offset, end)
                            }
                        }
                    }
                    for (card in cards) {
                        val id = card.id
                        val row = attachmentsById[id]
                        val width = (width - compoundPaddingLeft - compoundPaddingRight).coerceAtLeast(1)
                        val name = row?.name ?: card.alt.ifBlank { "附件" }
                        val hint = when {
                            row == null -> AttachmentImage.debugDetail(AttachmentImageFailureCode.ID_NOT_FOUND)
                            else -> style.failureHints[id]
                        }
                        val logicalSize = style.imageDimensions[id]
                        val logicalLong = logicalSize?.let {
                            LongImageTilePlanner.isLongImage(it.first, it.second)
                        } == true
                        val cardStart = contentStart + card.start
                        span(AttachmentDisplay(
                            row, name, card.image, card.widthPercent, card.alignment, card.horizontalBias,
                            selectedExtraPx = {
                                if (selectedImageStart == cardStart) imageToolbarReservePx else 0
                            },
                            logicalSize, logicalLong,
                            { row?.let { imageProvider?.invoke(it) ?: bitmaps[id] } }, hint,
                            width, dp(600), dp(8), code.toArgb(),
                        ), cardStart, contentStart + card.end)
                    }
                    if (index + 1 < lines.size && line.isNotBlank() && Regex("^ {0,3}(=+|-+)[ \\t]*$").matches(lines[index + 1])) {
                        styleOutsideCards(offset, end, ::span) { NativeHeadingSpan(headingTypeface, if (lines[index + 1].trimStart().startsWith('=')) 1 else 2) }
                        val markerStart = end + 1
                        val markerEnd = markerStart + lines[index + 1].length
                        variants(offset, markerEnd) { hidden, add -> if (hidden) add(HiddenSyntax(), markerStart, markerEnd) }
                    }
                }
                offset = end + 1; index++
            }
            if (staged) {
                setText(target, BufferType.EDITABLE)
                setSelection(selection.start.coerceAtMost(source.length), selection.end.coerceAtMost(source.length))
            }
            rendered = snapshot
            sourceCache = source
            editsSinceRender = 0
        } finally { updating = false }
        val selected = selectionStart to selectionEnd
        normalizeAttachmentSelection(text)
        if (selected != (selectionStart to selectionEnd)) publish()
        updateEditingSpans()
    }
}

/** ReplacementSpan cannot consume physical newlines. Hide only table-internal line breaks
 * in a live, equal-length view of the Editable; every source/selection offset stays identical. */
private class TableNewlineTransformation : android.text.method.TransformationMethod {
    override fun onFocusChanged(view: android.view.View?, sourceText: CharSequence?, focused: Boolean, direction: Int, previouslyFocusedRect: android.graphics.Rect?) = Unit
    override fun getTransformation(source: CharSequence, view: android.view.View): CharSequence {
        if (source !is Spanned) return source
        return object : CharSequence, Spanned, GetChars {
            override val length get() = source.length
            override fun get(index: Int): Char {
                val char = source[index]
                return if (char == '\n' && source.getSpans(index, index + 1, TableDisplay::class.java).isNotEmpty()) '\uFEFF' else char
            }
            override fun getChars(start: Int, end: Int, dest: CharArray, destoff: Int) { for (at in start until end) dest[destoff + at - start] = get(at) }
            override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = SpannableStringBuilder(this, startIndex, endIndex)
            override fun toString(): String = CharArray(length) { get(it) }.concatToString()
            override fun <T : Any?> getSpans(start: Int, end: Int, type: Class<T>): Array<T> = source.getSpans(start, end, type)
            override fun getSpanStart(tag: Any?) = source.getSpanStart(tag)
            override fun getSpanEnd(tag: Any?) = source.getSpanEnd(tag)
            override fun getSpanFlags(tag: Any?) = source.getSpanFlags(tag)
            override fun nextSpanTransition(start: Int, limit: Int, type: Class<*>?) = source.nextSpanTransition(start, limit, type)
        }
    }
}

private class NativeHeadingSpan(private val font: Typeface, private val level: Int) : MetricAffectingSpan() {
    override fun updateDrawState(textPaint: TextPaint) = applyHeading(textPaint)
    override fun updateMeasureState(textPaint: TextPaint) = applyHeading(textPaint)

    private fun applyHeading(textPaint: TextPaint) {
        textPaint.typeface = font
        textPaint.textSize *= when (level) {
            1 -> 26f / 16.5f
            2 -> 22f / 16.5f
            else -> 18f / 16.5f
        }
    }
}

private class HiddenSyntax : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) = 0
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) = Unit
}
private class RuleDisplay(private val width: Int, private val color: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) = width
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val line = Paint(paint).apply { this.color = this@RuleDisplay.color; strokeWidth = 2f }
        canvas.drawLine(x, (top + bottom) / 2f, x + width, (top + bottom) / 2f, line)
    }
}
private class TableDisplay(private val table: MdBlock.Table, private val width: Int, private val color: Int, private val padding: Int) : ReplacementSpan() {
    private val cellWidth = maxOf(width / table.header.size, padding * 20)
    private var panX = 0f
    private var layouts = emptyList<List<StaticLayout>>()
    private var heights = emptyList<Int>()
    private var totalHeight = 0
    fun pan(delta: Float) { panX = (panX + delta).coerceIn(0f, (cellWidth * table.header.size - width).coerceAtLeast(0).toFloat()) }
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        layouts = (listOf(table.header) + table.rows).mapIndexed { r, cells ->
            cells.mapIndexed { c, value ->
                val p = android.text.TextPaint(paint).apply { if (r == 0) typeface = Typeface.DEFAULT_BOLD }
                val rendered = nativeTableInline(value, color)
                StaticLayout.Builder.obtain(rendered, 0, rendered.length, p, (cellWidth - padding * 2).coerceAtLeast(1))
                    .setIncludePad(false).setAlignment(when(table.alignments[c]) { "center" -> Layout.Alignment.ALIGN_CENTER; "right" -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL }).build()
            }
        }
        heights = layouts.map { row -> (row.maxOfOrNull { it.height } ?: paint.fontSpacing.toInt()) + padding * 2 }
        totalHeight = heights.sum()
        fm?.apply { ascent = -totalHeight; top = ascent; descent = 0; bottom = 0 }
        return width
    }
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val border = Paint(paint).apply { style = Paint.Style.STROKE; strokeWidth = 1f; color = this@TableDisplay.color }
        val save = canvas.save()
        canvas.clipRect(x, (y - totalHeight).toFloat(), x + width, y.toFloat())
        var above = y - totalHeight
        layouts.forEachIndexed { r, cells ->
            cells.forEachIndexed { c, layout ->
                val left = x + c * cellWidth - panX
                canvas.drawRect(RectF(left, above.toFloat(), left + cellWidth, (above + heights[r]).toFloat()), border)
                val cellSave = canvas.save(); canvas.translate(left + padding, (above + padding).toFloat()); layout.draw(canvas); canvas.restoreToCount(cellSave)
            }
            above += heights[r]
        }
        canvas.restoreToCount(save)
    }
}
private fun nativeTableInline(source: String, accent: Int): SpannableString {
    val rendered = inlineMarkdown(source, androidx.compose.ui.graphics.Color(accent), androidx.compose.ui.graphics.Color.Transparent)
    val result = SpannableString(rendered.text)
    rendered.spanStyles.forEach { range ->
        fun put(span: Any) { result.setSpan(span, range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        val style = range.item
        if (style.fontWeight == FontWeight.Bold) put(StyleSpan(Typeface.BOLD))
        if (style.fontStyle == FontStyle.Italic) put(StyleSpan(Typeface.ITALIC))
        if (style.fontFamily == FontFamily.Monospace) put(TypefaceSpan("monospace"))
        if (style.textDecoration == TextDecoration.LineThrough) put(StrikethroughSpan())
        if (style.textDecoration == TextDecoration.Underline) put(UnderlineSpan())
        if (style.color != androidx.compose.ui.graphics.Color.Unspecified) put(ForegroundColorSpan(style.color.toArgb()))
    }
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
    val c = Dsh.colors
    val isDark = Dsh.dark
    val foreground = MaterialTheme.colorScheme.onBackground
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
    val cache = remember(document) { object : android.util.LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    } }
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
            else native?.readTap(position.x, position.y, activate, System.currentTimeMillis())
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
        view.refresh = { view.decorate(c.accent, c.codeBg, attachments, emptyMap(), isDark) }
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
    LaunchedEffect(native, isEditing, focusBody) {
        val input = native ?: return@LaunchedEffect
        if (isEditing && focusBody) {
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
        NoteGalleryViewer(files, images, index) { viewing = null }
    }
}

private class AttachmentDisplay(
    val row: AttachmentEntity?,
    private val name: String,
    private val imageReference: Boolean,
    val percent: Int,
    private val alignment: AttachmentAlignment,
    private val horizontalBias: Float?,
    private val selectedExtraPx: () -> Int = { 0 },
    private val dimensions: Pair<Int, Int>?,
    private val logicalLongImage: Boolean,
    private val bitmap: () -> Bitmap?,
    private val failureHint: String?,
    private val width: Int,
    private val heightLimit: Int,
    private val padding: Int,
    background: Int,
) : ReplacementSpan() {
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = background }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val image = imageReference || row?.mime?.startsWith("image/") == true
    val canResize get() = imageReference && imageBounds(0f, 0f) != null
    var height = 0
        private set

    private fun bitmapSize(picture: Bitmap?): Pair<Int, Int>? {
        if (picture != null) return picture.width to picture.height
        return dimensions?.takeIf { it.first > 0 && it.second > 0 }
    }

    private fun drawGeometry(picture: Bitmap?, percent: Int = this.percent): AttachmentImageLayout.ImageDrawGeometry? {
        val size = bitmapSize(picture) ?: return null
        val cropLong = logicalLongImage && picture == null
        return AttachmentImageLayout.computeImageDrawGeometry(
            bitmapWidth = size.first,
            bitmapHeight = size.second,
            containerWidthPx = width.toFloat(),
            horizontalPaddingPx = padding.toFloat(),
            widthFraction = percent / 100f,
            maxPreviewHeightPx = heightLimit.toFloat(),
            isLongImage = logicalLongImage,
            cropLongOnBitmap = cropLong,
        )
    }

    fun imageBounds(x: Float, y: Float, percent: Int = this.percent): RectF? {
        if (!image) return null
        val picture = bitmap()
        val geometry = drawGeometry(picture, percent) ?: return null
        val innerWidth = (width - padding * 2).coerceAtLeast(1).toFloat()
        val bias = ImageLayoutMath.resolvedBias(
            ImageLayoutMath.widthPercentToFraction(percent),
            alignment,
            horizontalBias,
        )
        val left = x + AttachmentImageLayout.horizontalInsetBias(
            innerWidth,
            geometry.dstWidth,
            bias,
            padding.toFloat(),
            percent >= 100,
        )
        val top = y + padding
        return RectF(left, top, left + geometry.dstWidth, top + geometry.dstHeight)
    }

    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        val imageHeight = imageBounds(0f, 0f)?.height()?.roundToInt()
        height = (imageHeight ?: paint.fontSpacing.roundToInt()) + padding * 2 + selectedExtraPx()
        fm?.apply { ascent = -height; top = ascent; descent = 0; bottom = 0 }
        return width
    }

    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val above = (y - height).toFloat()
        val picture = if (image) bitmap() else null
        val bounds = imageBounds(x, above)
        if (picture != null && bounds != null) {
            val geometry = drawGeometry(picture) ?: return
            val src = android.graphics.Rect(
                geometry.srcLeft,
                geometry.srcTop,
                geometry.srcLeft + geometry.srcWidth,
                geometry.srcTop + geometry.srcHeight,
            )
            canvas.drawBitmap(picture, src, bounds, bitmapPaint)
            if (logicalLongImage) {
                val badgePaint = TextPaint(paint).apply { textSize = paint.textSize * 0.65f }
                canvas.drawText("长图", bounds.right - badgePaint.measureText("长图") - padding,
                    bounds.bottom - padding / 2f, badgePaint)
            }
            return
        }
        borderPaint.color = (paint.color and 0x00FFFFFF) or 0x22000000
        canvas.drawRoundRect(x + padding / 2f, above + padding / 2f, x + width - padding / 2f, y - padding / 2f,
            padding.toFloat(), padding.toFloat(), borderPaint)
        canvas.drawRoundRect(x, above, x + width, y.toFloat(), padding.toFloat(), padding.toFloat(), cardPaint)
        val loading = image && picture == null && row != null && failureHint == null
        val label = when {
            image && loading -> "图片正在加载…"
            image -> AttachmentImage.unavailableLabel(loading = false, null)
            row == null -> "$name · 附件缺失"
            else -> "$name · 打开"
        }
        val labelPaint = TextPaint(paint)
        val clipped = TextUtils.ellipsize(label, labelPaint, (width - padding * 2).coerceAtLeast(0).toFloat(), TextUtils.TruncateAt.END)
        val baseY = above + padding - paint.ascent()
        canvas.drawText(clipped.toString(), x + padding, baseY, labelPaint)
        failureHint?.let { detail ->
            val debugPaint = TextPaint(paint).apply {
                textSize = paint.textSize * 0.72f
                color = (paint.color and 0x00FFFFFF) or 0x99000000.toInt()
            }
            canvas.drawText(detail, x + padding, baseY + paint.textSize * 1.05f, debugPaint)
        }
    }

}

private class GlyphDisplay(private val glyph: String) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) = paint.measureText(glyph).toInt()
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) { canvas.drawText(glyph, x, y.toFloat(), paint) }
}
