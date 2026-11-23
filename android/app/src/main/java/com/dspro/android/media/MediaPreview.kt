package com.dspro.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.Base64
import com.dspro.android.network.GhostSnifferParser
import com.dspro.android.network.webUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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

internal suspend fun downloadPostCollage(
    context: Context, addresses: List<String>, headers: Map<String, String>, http: HttpRedirectClient,
): File? {
    val platform = headers["Referer"]?.let(GhostSnifferParser::platform)
    val images = mutableListOf<Bitmap>()
    try {
        for (address in addresses.take(6)) {
            val uri = webUri(address) ?: continue
            val image = try {
                val bytes = http.get(uri, headers, { platform == null || platform.acceptsResource(it) }) { connection, _, status ->
                    if (status !in 200..299 || connection.contentLengthLong > MAX_IMAGE_BYTES ||
                        !connection.contentType.orEmpty().startsWith("image/", ignoreCase = true)) null
                    else connection.inputStream.use { it.readDistillBytes(MAX_IMAGE_BYTES) }
                }.body
                bytes?.let(::decodePostImage)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                null
            }
            if (image != null) images.add(image)
        }
        if (images.isEmpty()) return null
        val columns = minOf(images.size, if (images.size <= 4) 2 else 3)
        val rows = (images.size + columns - 1) / columns
        val edge = 480
        val collage = Bitmap.createBitmap(columns * edge, rows * edge, Bitmap.Config.RGB_565)
        try {
            val canvas = Canvas(collage)
            canvas.drawColor(collageBackground)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            images.forEachIndexed { index, image ->
                val x = index % columns * edge
                val y = index / columns * edge
                canvas.drawBitmap(image, null, fitInside(image, Rect(x, y, x + edge, y + edge)), paint)
            }
            currentCoroutineContext().ensureActive()
            val file = File.createTempFile("distill-post-", ".jpg", context.cacheDir)
            try {
                file.outputStream().use { check(collage.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
                return file
            } catch (error: Throwable) {
                file.delete()
                throw error
            }
        } finally {
            collage.recycle()
        }
    } catch (_: OutOfMemoryError) {
        return null
    } finally {
        images.forEach(Bitmap::recycle)
    }
}

private const val MAX_IMAGE_BYTES = 6 * 1024 * 1024

private fun decodePostImage(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val edge = maxOf(bounds.outWidth, bounds.outHeight)
    if (edge <= 0) return null
    var sample = 1
    while (edge / sample > 960) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
        BitmapFactory.Options().apply { inSampleSize = sample })
}
