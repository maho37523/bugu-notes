package com.dspro.android.testing

import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import android.text.style.ReplacementSpan
import android.view.MotionEvent
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dspro.android.MainActivity
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.ui.notes.MarkdownInput
import com.dspro.android.ui.notes.NoteDocument

/** Run the same native touch fixture against the archived and candidate APKs. */
internal object AttachmentEditorChecks {
    fun run(runner: Instrumentation, baseline: Boolean): String {
        fun onMain(block: () -> Unit) {
            var failure: Throwable? = null
            runner.runOnMainSync { try { block() } catch (error: Throwable) { failure = error } }
            failure?.let { throw it }
        }

        val activity = runner.startActivitySync(Intent(runner.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var input: MarkdownInput
        val first = "[same.txt](attachment:fixture-a)"
        val second = "[same.txt](attachment:fixture-b)"
        val image = if (baseline) "![long {bugu-width=65%}](attachment:fixture-long)" else "![long](attachment:fixture-long)"
        val missing = "[lost](attachment:missing)"
        val after = "Suffix"
        val raw = "中文😀 prefix$first$after\n$second\n$image\n$missing\n`$first`\n```\n$second\n```"
        val start = raw.indexOf(first)
        val end = start + first.length
        val rows = listOf("fixture-a", "fixture-b", "fixture-long").map { id ->
            AttachmentEntity(id, "note", "fixture", "same.txt", if (id == "fixture-long") "image/png" else "text/plain",
                "unused-synthetic-path", 32, createdAt = 1)
        }
        val clicked = mutableListOf<String>()
        var green: Bitmap? = null
        fun spans() = input.text.getSpans(0, input.text.length, ReplacementSpan::class.java)
            .filter { it.javaClass.simpleName == "AttachmentDisplay" }

        fun tap(offset: Int, card: Boolean, before: Boolean = false) {
            var x = 0f
            var y = 0f
            onMain {
                val layout = input.layout
                val line = if (before) layout.getLineForOffset(offset - 1) else layout.getLineForOffset(offset)
                val viewPosition = IntArray(2).also(input::getLocationOnScreen)
                x = viewPosition[0] + input.totalPaddingLeft + if (card) {
                    (layout.getLineLeft(line) + layout.getLineRight(line)) / 2
                } else if (before && line != layout.getLineForOffset(offset)) {
                    layout.getLineRight(line) - 1
                } else layout.getPrimaryHorizontal(offset) + if (before) -1 else 1
                y = (viewPosition[1] + input.totalPaddingTop - input.scrollY +
                    (layout.getLineTop(line) + layout.getLineBaseline(line)) / 2).toFloat()
            }
            val now = SystemClock.uptimeMillis()
            for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                val event = MotionEvent.obtain(now, now, action, x, y, 0)
                try { runner.sendPointerSync(event) } finally { event.recycle() }
            }
            runner.waitForIdleSync()
        }

        try {
            onMain {
                input = MarkdownInput(activity).apply {
                    setPadding(dp(18), dp(60), dp(18), dp(14))
                    showSoftInputOnFocus = false
                    attachmentClick = { clicked.add(it.id) }
                    sync(TextFieldValue(raw))
                }
                activity.setContentView(FrameLayout(activity).apply {
                    isFocusableInTouchMode = true
                    addView(input, FrameLayout.LayoutParams(input.dp(290), -1))
                    requestFocus()
                })
            }
            runner.waitForIdleSync()
            onMain {
                input.imageDimensions = mapOf("fixture-long" to (24 to 1600))
                input.refresh = { input.decorate(Color.Black, Color.LightGray, rows, emptyMap()) }
                input.refresh?.invoke()
            }
            runner.waitForIdleSync()
            if (baseline) {
                var idleCards = 0
                onMain {
                    idleCards = spans().size
                    check(spans().any { input.text.getSpanStart(it) == raw.indexOf(image) }) { "Old reader dropped the resized image" }
                }
                tap(start, card = false, before = true)
                var result = ""
                onMain {
                    input.requestFocus()
                    input.setSelection(start - 1)
                    input.refresh?.invoke()
                    result = "legacy adjacent tap opened=${clicked.toList()}, " +
                        "cards before/after focus=$idleCards/${spans().size}, raw preserved=${input.text.toString() == raw}"
                    check(spans().none { input.text.getSpanStart(it) == start }) { result }
                }
                return result
            }

            var heights = emptyList<Int>()
            onMain {
                val layout = input.layout
                val cards = spans().sortedBy { input.text.getSpanStart(it) }
                check(cards.size == 4) { "Wrong card count (code/placeholder): ${cards.size}" }
                heights = cards.map { card ->
                    val a = input.text.getSpanStart(card)
                    val b = input.text.getSpanEnd(card)
                    val line = layout.getLineForOffset(a)
                    check(layout.getLineStart(line) == a && layout.getLineEnd(line) in b..b + 1) {
                        "Card shares line with source at $a..$b: ${layout.getLineStart(line)}..${layout.getLineEnd(line)}"
                    }
                    layout.getLineBottom(line) - layout.getLineTop(line)
                }
                check(heights[2] in input.dp(240)..input.dp(320)) { "Long image not bounded: $heights" }
            }
            tap(start, card = false, before = true)
            onMain {
                check(clicked.isEmpty() && input.selectionStart in start - 1..start) {
                    "Before-card tap at ${input.selectionStart}, expected $start, opened $clicked"
                }
            }
            tap(end, card = false)
            onMain {
                check(clicked.isEmpty() && input.selectionStart in end..end + 1) {
                    "After-card tap at ${input.selectionStart}, expected $end, opened $clicked"
                }
            }
            tap(start, card = true)
            tap(raw.indexOf(second), card = true)
            onMain {
                check(clicked == listOf("fixture-a", "fixture-b")) { "Attachment hit mismatch: $clicked" }
                input.setSelection(start + 3)
                check(input.selectionStart == start)
                input.setSelection(start + 2, end - 2)
                check(input.selectionStart == start && input.selectionEnd == end)
                input.setSelection(end - 2, start + 2)
                check(input.selectionStart == end && input.selectionEnd == start)
                check(spans().size == 4 && input.text.toString() == raw)
                val cardLine = input.layout.getLineForOffset(start)
                check(input.layout.getLineBottom(cardLine) - input.layout.getLineTop(cardLine) == heights.first())

                green = Bitmap.createBitmap(24, 1600, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
                input.imageProvider = { green }
                val imageLine = input.layout.getLineForOffset(raw.indexOf(image))
                check(input.layout.getLineBottom(imageLine) - input.layout.getLineTop(imageLine) == heights[2])
                val drawn = Bitmap.createBitmap(input.width, input.height, Bitmap.Config.ARGB_8888)
                try {
                    input.draw(android.graphics.Canvas(drawn))
                    val x = input.totalPaddingLeft + input.layout.getLineLeft(imageLine).toInt() + input.dp(8) + 2
                    val y = input.totalPaddingTop + input.layout.getLineTop(imageLine) - input.scrollY + input.dp(40)
                    check(drawn.getPixel(x, y) == android.graphics.Color.GREEN)
                } finally { drawn.recycle() }
                val connection = checkNotNull(input.onCreateInputConnection(EditorInfo()))
                input.setSelection(end)
                connection.deleteSurroundingText(1, 0)
                check(input.text.toString() == raw.removeRange(start, end)) { "IME deletion cut a reference" }
                input.sync(TextFieldValue(raw, TextRange(end)))
                input.refresh?.invoke()
                connection.deleteSurroundingTextInCodePoints(1, 0)
                check(input.text.toString() == raw.removeRange(start, end))
                input.sync(TextFieldValue(raw, TextRange(end)))
                input.refresh?.invoke()
                val del = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DEL)
                input.onKeyDown(del.keyCode, del)
                check(input.text.toString() == raw.removeRange(start, end))
                input.sync(TextFieldValue(raw, TextRange(end)))
                input.refresh?.invoke()
                check(!connection.setComposingRegion(start + 2, end - 2))
                connection.beginBatchEdit()
                connection.setSelection(start + 2, start + 2)
                connection.commitText("X", 1)
                connection.endBatchEdit()
                check(input.text.toString() == raw.replaceRange(start, start, "X"))
                input.sync(TextFieldValue(raw, TextRange(end)))
                input.refresh?.invoke()
                connection.setComposingText("测试", 1)
                connection.setComposingText("中文输入", 1)
                connection.finishComposingText()
                check(input.text.toString() == raw.replaceRange(end, end, "中文输入"))
            }
            val repeated = "![square](attachment:fixture-long)"
            val imageDocument = NoteDocument("$repeated\n$repeated\n中文😀")
            val secondStart = repeated.length + 1
            onMain {
                input.imageDimensions = mapOf("fixture-long" to (256 to 256))
                input.resizeImage = { at, original, percent, revision ->
                    check(imageDocument.resizeImage(at, original, percent, revision))
                }
                input.documentRevision = imageDocument.revision
                input.sync(imageDocument.value)
                input.refresh?.invoke()
                input.scrollTo(0, 0)
            }
            runner.waitForIdleSync()
            onMain {
                val line = input.layout.getLineForOffset(secondStart)
                val side = minOf(input.width - input.compoundPaddingLeft - input.compoundPaddingRight - input.dp(8) * 2, input.dp(240))
                val right = input.totalPaddingLeft + input.layout.getLineLeft(line) + input.dp(8) + side
                val bottom = input.totalPaddingTop + input.layout.getLineBaseline(line) - input.dp(8) - input.scrollY
                val now = SystemClock.uptimeMillis()
                fun event(action: Int, x: Float, y: Float, time: Long) {
                    val event = MotionEvent.obtain(now, now + time, action, x, y, 0)
                    try { check(input.onTouchEvent(event)) } finally { event.recycle() }
                }
                event(MotionEvent.ACTION_DOWN, right - side / 2f, bottom - side / 2f, 0)
                event(MotionEvent.ACTION_UP, right - side / 2f, bottom - side / 2f, 40)
                check(clicked == listOf("fixture-a", "fixture-b")) { "An image selection unexpectedly opened an attachment" }
                event(MotionEvent.ACTION_DOWN, right, bottom.toFloat(), 60)
                event(MotionEvent.ACTION_MOVE, right - side / 3f, bottom - side / 3f, 100)
                check(imageDocument.revision == 0)
                event(MotionEvent.ACTION_CANCEL, right - side / 3f, bottom - side / 3f, 140)
                check(imageDocument.revision == 0)
                event(MotionEvent.ACTION_DOWN, right, bottom.toFloat(), 180)
                event(MotionEvent.ACTION_MOVE, right - side / 3f, bottom - side / 3f, 220)
                check(imageDocument.revision == 0)
                event(MotionEvent.ACTION_UP, right - side / 3f, bottom - side / 3f, 260)
                check(imageDocument.revision == 1)
                val resized = "![square {bugu-width=67%}](attachment:fixture-long)"
                check(imageDocument.readMarkdown() == "$repeated\n$resized\n中文😀")
                imageDocument.undo()
                check(imageDocument.readMarkdown() == "$repeated\n$repeated\n中文😀")
            }
            return "legacy blocks, narrow layout, same-name hit testing, atomic selection/deletion, long-image dimensions, native resize/cancel and Chinese composition protocol"
        } finally {
            onMain { input.imageProvider = null; green?.recycle(); activity.finish() }
        }
    }
}
