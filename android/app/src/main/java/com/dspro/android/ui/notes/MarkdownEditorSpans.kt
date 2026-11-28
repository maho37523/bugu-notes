package com.dspro.android.ui.notes

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.*
import android.text.style.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.dspro.android.data.notes.AttachmentAlignment
import com.dspro.android.data.notes.AttachmentEntity
import com.dspro.android.data.notes.AttachmentImage
import com.dspro.android.data.notes.AttachmentImageLayout
import com.dspro.android.data.notes.ImageLayoutMath
import com.dspro.android.ui.MdBlock
import kotlin.math.roundToInt
import com.dspro.android.ui.inlineMarkdown

/** ReplacementSpan cannot consume physical newlines. Hide only table-internal line breaks
 * in a live, equal-length view of the Editable; every source/selection offset stays identical. */
internal class TableNewlineTransformation : android.text.method.TransformationMethod {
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

internal class NativeHeadingSpan(private val font: Typeface, private val level: Int) : MetricAffectingSpan() {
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

internal class HiddenSyntax : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) = 0
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) = Unit
}
internal class RuleDisplay(private val width: Int, private val color: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) = width
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val line = Paint(paint).apply { this.color = this@RuleDisplay.color; strokeWidth = 2f }
        canvas.drawLine(x, (top + bottom) / 2f, x + width, (top + bottom) / 2f, line)
    }
}
internal class TableDisplay(private val table: MdBlock.Table, private val width: Int, private val color: Int, private val padding: Int) : ReplacementSpan() {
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
internal fun nativeTableInline(source: String, accent: Int): SpannableString {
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
internal class AttachmentDisplay(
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

internal class GlyphDisplay(private val glyph: String) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?) = paint.measureText(glyph).toInt()
    override fun draw(canvas: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) { canvas.drawText(glyph, x, y.toFloat(), paint) }
}
