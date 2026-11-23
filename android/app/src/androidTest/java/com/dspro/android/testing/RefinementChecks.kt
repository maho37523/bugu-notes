package com.dspro.android.testing

import android.app.Instrumentation
import android.content.Intent
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.dspro.android.ui.notes.MarkdownInput
import com.dspro.android.ui.notes.NoteDocument
import com.dspro.android.ui.notes.automaticEdit

/** Executed only after the runner's disposable-emulator guard. Uses synthetic text. */
internal object RefinementChecks {
    var longLayoutMillis: Long = 0
        private set
    var longEditMillis: Long = 0
        private set
    fun run(runner: Instrumentation) {
        fun onMain(block: () -> Unit) {
            var failure: Throwable? = null
            runner.runOnMainSync { try { block() } catch (error: Throwable) { failure = error } }
            failure?.let { throw it }
        }
        val activity = runner.startActivitySync(Intent(runner.targetContext, com.dspro.android.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        lateinit var input: MarkdownInput
        val source = "alpha 中文😀\n\nsecond paragraph\n\n# Heading\n\n| A | B |\n| --- | --- |\n| one | two |\n\n```\n**raw**\n```"
        val document = NoteDocument(source)
        onMain {
            input = MarkdownInput(activity)
            // MainActivity draws edge to edge; keep synthetic touch points below system bars.
            input.setPadding(input.dp(22), input.dp(64), input.dp(22), input.dp(14))
            input.changed = { next -> val value = automaticEdit(document.value, next); document.edit(value, typing = value == next) }
            input.sync(document.value)
            val frame = android.widget.FrameLayout(activity)
            frame.addView(input, android.widget.FrameLayout.LayoutParams(-1, -1))
            activity.setContentView(frame)
        }
        runner.waitForIdleSync()
        onMain {
            input.movementMethod = null
            input.movementMethod = android.text.method.ArrowKeyMovementMethod.getInstance()
            input.clearFocus()
            input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            check(input.text.toString() == source)
            val display = input.transformationMethod.getTransformation(input.text, input)
            check(display.length == source.length && display.toString().replace('\uFEFF', '\n') == source)
            input.requestFocus()
            input.setSelection(3)
            input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            check(input.selectionStart == 3 && input.text.toString() == source)
            val selection = TextRange(source.indexOf("paragraph") + 4, 2)
            input.setSelection(selection.start, selection.end)
            check(document.value.selection == selection)
            val connection = requireNotNull(input.onCreateInputConnection(EditorInfo()))
            connection.beginBatchEdit()
            connection.commitText("replacement😀", 1)
            connection.endBatchEdit()
            val replaced = source.replaceRange(selection.min, selection.max, "replacement😀")
            check(document.readMarkdown() == replaced) { "Cross-paragraph replacement lost source" }
            document.undo(); input.sync(document.value)
            check(input.text.toString() == source && document.value.selection == selection)
            document.redo(); input.sync(document.value)
            check(input.text.toString() == replaced)
            input.setSelection(2)
            connection.beginBatchEdit(); connection.setComposingText("中文", 1); connection.endBatchEdit()
            check(document.value.composition != null) { "Composition missing from global value" }
            val composing = input.text.toString()
            input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            check(input.text.toString() == composing)
            connection.setComposingText("中文输入", 1)
            check(document.value.composition != null)
            connection.finishComposingText()
            check(document.value.composition == null)
            check(document.readMarkdown() == input.text.toString())
            document.edit(TextFieldValue("", TextRange.Zero)); input.sync(document.value)
            connection.commitText("(", 1); input.sync(document.value)
            check(input.text.toString() == "()" && input.selectionStart == 1) { "Native IME single-key pairing failed" }
            connection.commitText(")", 1); input.sync(document.value)
            check(input.text.toString() == "()" && input.selectionStart == 2)
            document.edit(TextFieldValue("- item", TextRange(6))); input.sync(document.value)
            connection.commitText("\n", 1); input.sync(document.value)
            check(input.text.toString() == "- item\n- ") { "Native list continuation failed" }
            val before = document.revision
            input.setSelection(1)
            check(document.revision == before) { "Selection created a text undo record" }
            input.clearFocus(); input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            check(document.readMarkdown() == input.text.toString())
            // Actual text layout maps a mid-word point back to its global source position.
            input.requestFocus(); input.sync(TextFieldValue("abcdef\n\n中文😀 second", TextRange(3)))
        }
        runner.waitForIdleSync()
        onMain {
            val x = input.totalPaddingLeft + input.layout.getPrimaryHorizontal(3)
            val y = input.totalPaddingTop + (input.layout.getLineTop(0) + input.layout.getLineBottom(0)) / 2f
            val time = android.os.SystemClock.uptimeMillis()
            input.dispatchTouchEvent(android.view.MotionEvent.obtain(time, time, android.view.MotionEvent.ACTION_DOWN, x, y, 0))
            input.dispatchTouchEvent(android.view.MotionEvent.obtain(time, time + 30, android.view.MotionEvent.ACTION_UP, x, y, 0))
            check(input.selectionStart == 3) { "Mid-word tap placed cursor at ${input.selectionStart}" }
        }
        var start = 0f to 0f
        var end = 0f to 0f
        onMain {
            val location = IntArray(2); input.getLocationOnScreen(location)
            start = (location[0] + input.totalPaddingLeft + input.layout.getPrimaryHorizontal(1)) to
                (location[1] + input.totalPaddingTop + (input.layout.getLineTop(0) + input.layout.getLineBottom(0)) / 2f)
            end = (location[0] + input.totalPaddingLeft + input.layout.getPrimaryHorizontal(input.text.length - 1)) to
                (location[1] + input.totalPaddingTop + (input.layout.getLineTop(2) + input.layout.getLineBottom(2)) / 2f)
        }
        var downAt = android.os.SystemClock.uptimeMillis()
        fun touch(action: Int, point: Pair<Float, Float>) {
            if (action == android.view.MotionEvent.ACTION_DOWN) downAt = android.os.SystemClock.uptimeMillis()
            val properties = android.view.MotionEvent.PointerProperties().apply { id = 0; toolType = android.view.MotionEvent.TOOL_TYPE_FINGER }
            val coordinates = android.view.MotionEvent.PointerCoords().apply { x = point.first; y = point.second; pressure = 1f; size = 1f }
            val event = android.view.MotionEvent.obtain(downAt, android.os.SystemClock.uptimeMillis(), action, 1, arrayOf(properties), arrayOf(coordinates), 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
            runner.sendPointerSync(event); event.recycle()
        }
        touch(android.view.MotionEvent.ACTION_DOWN, start)
        Thread.sleep(650)
        touch(android.view.MotionEvent.ACTION_UP, start)
        Thread.sleep(500) // Let the platform action mode and handle windows become visible.
        runner.waitForIdleSync()
        onMain {
            check(input.selectionStart != input.selectionEnd) { "Long press failed to select a word" }
            val location = IntArray(2); input.getLocationOnScreen(location)
            val line = input.layout.getLineForOffset(input.selectionEnd)
            start = (location[0] + input.totalPaddingLeft + input.layout.getPrimaryHorizontal(input.selectionEnd) + input.dp(12)) to
                (location[1] + input.totalPaddingTop + input.layout.getLineBottom(line, false) + input.dp(10)).toFloat()
            // Drag below the floating toolbar and beyond the final line; the native handle
            // clamps to the end of the document while crossing the intervening blank line.
            end = (location[0] + input.width - input.dp(40)).toFloat() to
                (location[1] + input.totalPaddingTop + input.layout.height + input.dp(160)).toFloat()
        }
        runner.uiAutomation.takeScreenshot()?.let { bitmap ->
            java.io.File(runner.targetContext.cacheDir, "v062-selection-before.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        android.util.Log.i("BuguV062Test", "Synthetic handle start=$start end=$end")
        // Android extends a long-pressed selection through its end handle, rather than the
        // initiating finger after release. Exercise the platform handle across the blank line.
        touch(android.view.MotionEvent.ACTION_DOWN, start)
        for (step in 1..16) {
            val fraction = step / 16f
            touch(android.view.MotionEvent.ACTION_MOVE, (start.first + (end.first - start.first) * fraction) to (start.second + (end.second - start.second) * fraction))
            Thread.sleep(30)
        }
        touch(android.view.MotionEvent.ACTION_UP, end)
        runner.waitForIdleSync()
        onMain {
            check(maxOf(input.selectionStart, input.selectionEnd) > 8 && minOf(input.selectionStart, input.selectionEnd) < 6) { "Selection handle did not cross paragraphs: ${input.selectionStart}:${input.selectionEnd}" }
        }
        val tableScrollSource = "| A | B |\n| --- | --- |\n| one | two |\n\n" + "Paragraph after table.\n\n".repeat(100)
        onMain {
            input.isFocusable = false; input.clearFocus()
            input.sync(TextFieldValue(tableScrollSource, TextRange.Zero))
            input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            input.scrollTo(0, 0)
        }
        runner.waitForIdleSync()
        onMain {
            val x = input.width / 2f
            val y = input.totalPaddingTop + input.layout.getLineBottom(0) / 2f
            val time = android.os.SystemClock.uptimeMillis()
            fun local(action: Int, yy: Float, elapsed: Long) {
                val event = android.view.MotionEvent.obtain(time, time + elapsed, action, x, yy, 0)
                input.dispatchTouchEvent(event); event.recycle()
            }
            local(android.view.MotionEvent.ACTION_DOWN, y, 0)
            local(android.view.MotionEvent.ACTION_MOVE, y - input.dp(60), 100)
            local(android.view.MotionEvent.ACTION_UP, y - input.dp(60), 150)
            check(input.scrollY > 0 && input.text.toString() == tableScrollSource) { "Table vertical scroll changed text or did not scroll" }
        }
        onMain {
            val longSource = (1..400).joinToString("\n\n") { "## Section $it\n\nParagraph 中文😀 **bold** with [link](https://example.com) and `code`." }
            input.isFocusable = false
            input.clearFocus()
            input.sync(TextFieldValue(longSource, TextRange.Zero))
            val begin = android.os.SystemClock.elapsedRealtime()
            input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            longLayoutMillis = android.os.SystemClock.elapsedRealtime() - begin
            check(input.text.toString() == longSource)
            input.isFocusable = true
            input.isFocusableInTouchMode = true
            input.requestFocus()
            val editedLong = longSource.replaceFirst("Section 200", "Section 中文200")
            input.sync(TextFieldValue(editedLong, TextRange(editedLong.indexOf("中文200"))))
            val editBegin = android.os.SystemClock.elapsedRealtime()
            input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            longEditMillis = android.os.SystemClock.elapsedRealtime() - editBegin
            check(input.text.toString() == editedLong)
            fun spans(view: MarkdownInput): List<String> = view.text.getSpans(0, view.text.length, android.text.style.CharacterStyle::class.java).map { span ->
                val style = if (span is android.text.style.StyleSpan) ":${span.style}" else ""
                "${span.javaClass.simpleName}$style:${view.text.getSpanStart(span)}:${view.text.getSpanEnd(span)}"
            }.sorted()
            val samples = listOf(
                "# H\n\none **bold**\n\n| A | B |\n| --- | --- |\n| x | y |",
                "# H\n\n中文😀 one **bold**\nnew line\n\n| A | B |\n| --- | --- |\n| x | y |",
                "# H\n\n中文😀 one **bold**\nnew line\n\n| A | B |\n| - | - |\n| x | y |",
                "```\n# H\n\n中文😀 **raw**\n```\n\nSetext\n---",
                "# H\n\nplain text\n\nSetext\n---",
            )
            input.isFocusable = false
            input.clearFocus()
            samples.forEach { sample ->
                input.sync(TextFieldValue(sample, TextRange.Zero)); input.clearFocus()
                input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
                val reference = MarkdownInput(activity)
                reference.layoutParams = android.widget.FrameLayout.LayoutParams(input.width, 800)
                reference.sync(TextFieldValue(sample, TextRange.Zero))
                reference.measure(android.view.View.MeasureSpec.makeMeasureSpec(input.width, android.view.View.MeasureSpec.EXACTLY), android.view.View.MeasureSpec.makeMeasureSpec(800, android.view.View.MeasureSpec.AT_MOST))
                reference.layout(0, 0, input.width, 800)
                reference.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
                val actual = spans(input); val expected = spans(reference)
                check(input.text.toString() == sample && actual == expected) { "Incremental styles differ: missing=${expected - actual.toSet()}, extra=${actual - expected.toSet()}, focus=${input.hasFocus()}:${reference.hasFocus()}" }
            }
            val cursorSource = "# First\n\nsecond **bold**\n\n" + "more text\n".repeat(200)
            input.isFocusableInTouchMode = true
            input.requestFocus()
            check(input.hasFocus() && input.isNestedScrollingEnabled && input.overScrollMode == android.view.View.OVER_SCROLL_ALWAYS)
            input.sync(TextFieldValue(cursorSource, TextRange(cursorSource.indexOf("second"))))
            input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            fun foldedHeading(): Any = input.text.getSpans(0, 1, android.text.style.ReplacementSpan::class.java)
                .single { it.javaClass.simpleName == "HiddenSyntax" }
            val headingBefore = foldedHeading()
            input.setSelection(2)
            check(input.text.getSpanStart(headingBefore) == -1)
            input.setSelection(cursorSource.indexOf("second"))
            input.scrollTo(0, 80)
            input.decorate(Color.Black, Color.LightGray, emptyList(), emptyMap())
            check(foldedHeading() === headingBefore && input.text.toString() == cursorSource)
            input.decorate(Color.White, Color.DarkGray, emptyList(), emptyMap(), isDark = true)
            check(foldedHeading() !== headingBefore)
            input.sync(TextFieldValue(cursorSource.removePrefix("# First"), TextRange(3)))
            input.sync(TextFieldValue(cursorSource, TextRange(cursorSource.indexOf("second"))))
            input.decorate(Color.White, Color.DarkGray, emptyList(), emptyMap(), isDark = true)
            check(input.text.getSpanStart(foldedHeading()) == 0)
            val preferences = com.dspro.android.ui.WorkspacePreferences(runner.targetContext)
            val fixtureKey = "v062-time-fixture"
            preferences.clearDraftTime(fixtureKey)
            val fixedTime = preferences.draftTitle(fixtureKey)
            check(com.dspro.android.ui.WorkspacePreferences(runner.targetContext).draftTitle(fixtureKey) == fixedTime)
            preferences.clearDraftTime(fixtureKey)
        }
        val imageSource = "![fixture](attachment:v062-image)"
        onMain {
            val bitmap = android.graphics.Bitmap.createBitmap(32, 16, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.GREEN) }
            val row = com.dspro.android.data.notes.AttachmentEntity("v062-image", "note", "fixture", "fixture.png", "image/png", "unused-synthetic-path", 32, createdAt = 1)
            input.imageDimensions = mapOf(row.id to (32 to 16))
            input.sync(TextFieldValue(imageSource, TextRange.Zero)); input.clearFocus()
            input.decorate(Color.Black, Color.LightGray, listOf(row), mapOf(row.id to bitmap))
            input.scrollTo(0, 0)
        }
        runner.waitForIdleSync()
        onMain {
            val result = android.graphics.Bitmap.createBitmap(input.width, input.height, android.graphics.Bitmap.Config.ARGB_8888)
            input.draw(android.graphics.Canvas(result))
            val x = input.totalPaddingLeft + (input.width - input.totalPaddingLeft - input.totalPaddingRight) / 2
            val y = input.totalPaddingTop + (input.width - input.totalPaddingLeft - input.totalPaddingRight) / 4
            val pixel = result.getPixel(x, y)
            check(pixel == android.graphics.Color.GREEN && input.layout.lineCount == 1 && input.text.toString() == imageSource) {
                val metrics = input.text.getSpans(0, input.text.length, android.text.style.MetricAffectingSpan::class.java)
                    .joinToString { "${it.javaClass.simpleName}:${input.text.getSpanStart(it)}:${input.text.getSpanEnd(it)}" }
                "Inline attachment: pixel=$pixel, lines=${input.layout.lineCount}, focus=${input.hasFocus()}, " +
                    "scroll=${input.scrollY}, exact source=${input.text.toString() == imageSource}, metrics=$metrics"
            }
        }
        onMain { activity.finish() }
    }
}
