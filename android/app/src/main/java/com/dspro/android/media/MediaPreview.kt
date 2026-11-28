package com.dspro.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlin.math.roundToInt

private val collageBackground = Color.rgb(24, 24, 24)

internal fun fitInside(image: Bitmap, bounds: Rect): Rect {
    val scale = minOf(bounds.width().toFloat() / image.width, bounds.height().toFloat() / image.height)
    val width = (image.width * scale).roundToInt().coerceAtLeast(1)
    val height = (image.height * scale).roundToInt().coerceAtLeast(1)
    val left = bounds.left + (bounds.width() - width) / 2
    val top = bounds.top + (bounds.height() - height) / 2
    return Rect(left, top, left + width, top + height)
}

internal fun writePreview(context: Context, bitmap: Bitmap): File {
    val directory = File(context.filesDir, "collages")
    check(directory.mkdirs() || directory.isDirectory)
    val output = File(directory, "collage_${System.currentTimeMillis()}-${UUID.randomUUID()}.jpg")
    try {
        output.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, it)) { "无法保存媒体预览" } }
        return output
    } catch (error: Throwable) {
        output.delete()
        throw error
    }
}

internal fun previewBase64(file: File, edge: Int, square: Boolean = false): String {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    val edgePx = maxOf(bounds.outWidth, bounds.outHeight)
    require(edgePx > 0) { "媒体预览无法读取" }
    var sample = 1
    while (edgePx / sample > edge * 2) sample *= 2
    val original = requireNotNull(
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample }),
    ) { "媒体预览无法读取" }
    try {
        val ratio = minOf(1f, edge.toFloat() / maxOf(original.width, original.height))
        val bitmap = if (square && original.width != original.height) {
            Bitmap.createBitmap(edge, edge, Bitmap.Config.ARGB_8888)
        } else {
            Bitmap.createScaledBitmap(original, (original.width * ratio).roundToInt().coerceAtLeast(1),
                (original.height * ratio).roundToInt().coerceAtLeast(1), true)
        }
        try {
            if (square && original.width != original.height) {
                val canvas = Canvas(bitmap)
                canvas.drawColor(collageBackground)
                canvas.drawBitmap(original, null, fitInside(original, Rect(0, 0, edge, edge)), Paint(Paint.FILTER_BITMAP_FLAG))
            }
            val jpg = ByteArrayOutputStream()
            check(bitmap.compress(Bitmap.CompressFormat.JPEG, 80, jpg))
            return Base64.encodeToString(jpg.toByteArray(), Base64.NO_WRAP)
        } finally { if (bitmap !== original) bitmap.recycle() }
    } finally { original.recycle() }
}