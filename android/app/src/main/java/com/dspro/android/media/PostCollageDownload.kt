package com.dspro.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import com.dspro.android.network.GhostSnifferParser
import com.dspro.android.network.webUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.roundToInt

internal suspend fun downloadPostCollage(
    context: Context,
    addresses: List<String>,
    headers: Map<String, String>,
    http: HttpRedirectClient,
    onProgress: (completed: Int, total: Int) -> Unit = { _, _ -> },
): File? {
    val platform = headers["Referer"]?.let(GhostSnifferParser::platform)
    val images = mutableListOf<Bitmap>()
    val total = addresses.take(6).size.coerceAtLeast(1)
    try {
        for ((index, address) in addresses.take(6).withIndex()) {
            val uri = webUri(address) ?: continue
            val image = try {
                val bytes = http.get(uri, headers, { platform == null || platform.acceptsResource(it) }) { connection, _, status ->
                    if (status !in 200..299 || connection.contentLengthLong > MAX_POST_IMAGE_BYTES ||
                        !connection.contentType.orEmpty().startsWith("image/", ignoreCase = true)) null
                    else connection.inputStream.use { it.readDistillBytes(MAX_POST_IMAGE_BYTES) }
                }.body
                bytes?.let(::decodePostImage)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                currentCoroutineContext().ensureActive()
                null
            }
            if (image != null) images.add(image)
            onProgress(index + 1, total)
        }
        if (images.isEmpty()) return null
        val columns = minOf(images.size, if (images.size <= 4) 2 else 3)
        val rows = (images.size + columns - 1) / columns
        val edge = 480
        val collage = Bitmap.createBitmap(columns * edge, rows * edge, Bitmap.Config.RGB_565)
        try {
            val canvas = Canvas(collage)
            canvas.drawColor(postCollageBackground)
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

private val postCollageBackground = android.graphics.Color.rgb(24, 24, 24)
private const val MAX_POST_IMAGE_BYTES = 6 * 1024 * 1024

private fun decodePostImage(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    val edge = maxOf(bounds.outWidth, bounds.outHeight)
    if (edge <= 0) return null
    var sample = 1
    while (edge / sample > 960) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}