package com.dspro.android.ui.notes

import android.content.Context
import android.graphics.Bitmap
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextDecoration
import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.AttachmentImage
import com.dspro.android.data.notes.NoteAttachmentMarkdown
import androidx.core.view.doOnNextLayout
import com.dspro.android.data.notes.AttachmentImageFailureCode
import com.dspro.android.ui.LongImageTilePlanner
import kotlin.math.roundToInt
import com.dspro.android.ui.Dsh
import com.dspro.android.ui.MarkdownParser
import com.dspro.android.ui.MdBlock
import com.dspro.android.ui.inlineMarkdown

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
        val spanX = totalPaddingLeft + layout.getPrimaryHorizontal(offset)
        val baseline = totalPaddingTop + layout.getLineBaseline(line)
        val top = (baseline - span.height).toFloat()
        return span.imageBounds(spanX, top, percent)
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
