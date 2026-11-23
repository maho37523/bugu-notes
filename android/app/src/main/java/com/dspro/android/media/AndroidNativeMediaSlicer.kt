package com.dspro.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.StatFs
import com.dspro.android.domain.media.MediaSource
import com.dspro.android.domain.media.SlicedMediaPayload
import com.dspro.android.domain.media.VisualGridPlanner
import com.dspro.android.network.GhostSnifferParser
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.webUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import kotlin.math.roundToInt

internal class AndroidNativeMediaSlicer(
    private val context: Context,
    private val http: HttpRedirectClient = HttpRedirectClient(),
) {
    suspend fun durationSeconds(source: String): Long = withContext(Dispatchers.IO) {
        val uri = Uri.parse(source)
        val reader = MediaMetadataRetriever()
        try {
            when (uri.scheme) {
                "file" -> reader.setDataSource(requireNotNull(uri.path))
                "content" -> reader.setDataSource(context, uri)
                else -> return@withContext 60L
            }
            val durationMs = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: return@withContext 60L
            (durationMs + 999) / 1000
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            60L
        } finally {
            reader.release()
        }
    }
    suspend fun sliceLocalUri(context: Context, uri: Uri, visualPrimary: Boolean = false): Result<SlicedMediaPayload> =
        slice(visualPrimary) { reader ->
        require(uri.scheme == "file" || uri.scheme == "content")
        try {
            reader.setDataSource(context, uri)
            null
        } catch (error: RuntimeException) {
            if (uri.scheme != "content") throw IllegalStateException("无法打开本地视频", error)
            val cache = File.createTempFile("shared-video-", ".media", context.cacheDir)
            var opened = false
            try {
                val input = checkNotNull(context.contentResolver.openInputStream(uri))
                input.use {
                    cache.outputStream().buffered().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val size = input.read(buffer)
                            if (size < 0) break
                            output.write(buffer, 0, size)
                        }
                    }
                }
                reader.setDataSource(cache.absolutePath)
                opened = true
                cache
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                throw IllegalStateException("无法读取分享的视频，请重新分享", failure)
            } finally {
                if (!opened) cache.delete()
            }
        }
    }

    suspend fun slice(video: MediaSource, platform: SocialPlatform? = null, visualPrimary: Boolean = false): Result<SlicedMediaPayload> =
        slice(visualPrimary) { reader ->
        val cache = File.createTempFile("distill-video-", ".mp4", context.cacheDir)
        try {
            try { download(video, cache, platform) } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val detail = when (error) {
                    is SocketTimeoutException -> "网络超时"
                    is IllegalStateException -> error.message
                    else -> "连接中断"
                }
                throw IllegalStateException("MP4 下载失败（$detail）", error)
            }
            try { reader.setDataSource(cache.absolutePath) } catch (error: RuntimeException) {
                throw IllegalStateException("MP4 无法解码", error)
            }
            cache
        } catch (error: Throwable) {
            cache.delete()
            throw error
        }
    }

    suspend fun downloadForTranscript(video: MediaSource, platform: SocialPlatform?, audioOnly: Boolean): File {
        val uri = requireNotNull(webUri(video.url))
        val file = File.createTempFile("distill-track-", if (audioOnly) ".m4a" else ".mp4", context.cacheDir)
        var complete = false
        try {
            http.get(uri, video.headers + ("Accept-Encoding" to "identity"),
                { (platform == null || platform.acceptsResource(it)) && webUri(it.toASCIIString()) != null }) { connection, _, status ->
                check(status == HttpURLConnection.HTTP_OK) { "媒体下载失败（HTTP $status）" }
                val type = connection.contentType.orEmpty().substringBefore(';').trim().lowercase()
                check(type in setOf("application/mp4", "application/octet-stream", "binary/octet-stream", "") ||
                    type.startsWith(if (audioOnly) "audio/" else "video/")) { "服务器未返回可解码媒体" }
                downloadMediaBody(connection, file, minOf(StatFs(context.cacheDir.absolutePath).availableBytes - 150_000_000L, 500_000_000L))
            }
            complete = true
            return file
        } finally {
            if (!complete) file.delete()
        }
    }

    private suspend fun slice(visualPrimary: Boolean, setSource: suspend (MediaMetadataRetriever) -> File?): Result<SlicedMediaPayload> {
        val files = mutableListOf<File>()
        var completed = false
        try {
            val result = withContext(Dispatchers.IO) {
                var cache: File? = null
                val reader = MediaMetadataRetriever()
                try {
                    cache = setSource(reader)
                    val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    require(duration > 0) { "无法读取视频时长" }
                    render(reader, duration, files, visualPrimary)
                } finally {
                    try {
                        runCatching { reader.release() }
                    } finally {
                        cache?.delete()
                    }
                }
            }
            completed = true
            return Result.success(result)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            return Result.failure(error)
        } catch (error: OutOfMemoryError) {
            return Result.failure(IllegalStateException("设备无法安全解码此视频", error))
        } finally {
            if (!completed) files.forEach { it.delete() }
        }
    }

    private suspend fun download(video: MediaSource, file: File, sourcePlatform: SocialPlatform?) {
        val uri = requireNotNull(webUri(video.url))
        val headers = video.headers + mapOf("Range" to "bytes=0-${MAX_CACHE_BYTES - 1}", "Accept-Encoding" to "identity")
        val platform = sourcePlatform ?: video.headers["Referer"]?.let(GhostSnifferParser::platform)
        http.get(uri, headers, { platform == null || platform.acceptsResource(it) }) { connection, _, status ->
            check(status == HttpURLConnection.HTTP_OK || status == HttpURLConnection.HTTP_PARTIAL &&
                connection.getHeaderField("Content-Range").orEmpty().startsWith("bytes 0-")) { "HTTP $status" }
            val type = connection.contentType.orEmpty().substringBefore(';').trim().lowercase()
            check(type in setOf("video/mp4", "application/mp4", "application/octet-stream", "binary/octet-stream", "")) {
                "服务器未返回 MP4"
            }
            connection.inputStream.use { input ->
                file.outputStream().buffered().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var remaining = MAX_CACHE_BYTES
                    while (remaining > 0) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer, 0, minOf(buffer.size, remaining))
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        remaining -= count
                    }
                }
            }
            check(file.length() > 0) { "视频缓存为空" }
        }
    }

    private suspend fun render(
        reader: MediaMetadataRetriever, duration: Long, files: MutableList<File>, visualPrimary: Boolean,
    ): SlicedMediaPayload {
        val width = reader.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = reader.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        require(width > 0 && height > 0) { "媒体没有视频画面" }
        val rotation = reader.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        val scale = minOf(1.0, 1536.0 / maxOf(width, height))
        val scaledWidth = (width * scale).roundToInt().coerceAtLeast(1)
        val scaledHeight = (height * scale).roundToInt().coerceAtLeast(1)

        val strips = mutableListOf<ByteArray>()
        val panoramas = mutableMapOf<Int, ByteArray>()
        val changes = mutableListOf<VisualGridPlanner.Change>()
        var stripHeight = 0
        var previousRoi: IntArray? = null
        var previousScene: IntArray? = null
        var cover: File? = null
        var fallbackCover: ByteArray? = null
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val sampleTimes = if (visualPrimary) VisualGridPlanner.visualPrimaryTimesMs(duration)
            else VisualGridPlanner.sampleTimesMs(duration)
        fun panoramaPick(changes: List<VisualGridPlanner.Change>) =
            if (visualPrimary) VisualGridPlanner.visualPrimaryPanoramaIndices(changes)
            else VisualGridPlanner.panoramaIndices(changes)
        for ((index, time) in sampleTimes.withIndex()) {
            currentCoroutineContext().ensureActive()
            val frame = if (Build.VERSION.SDK_INT >= 27) {
                val rotated = rotation in setOf(90, 270)
                reader.getScaledFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST,
                    if (rotated) scaledHeight else scaledWidth, if (rotated) scaledWidth else scaledHeight)
            } else reader.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
            if (frame == null) continue
            try {
                val crop = VisualGridPlanner.subtitleRoi(frame.width, frame.height)
                val roi = Rect(crop.left, crop.top, crop.right, crop.bottom)
                val signature = signature(frame, roi, 32, 8, paint)
                if (VisualGridPlanner.keepSubtitle(previousRoi, signature)) {
                    previousRoi = signature
                    if (stripHeight == 0) stripHeight = (roi.height().toFloat() * CELL / roi.width())
                        .roundToInt().coerceIn(1, 480)
                    strips += jpeg(frame, roi, CELL, stripHeight, paint)
                }
                val scene = signature(frame, null, 64, 36, paint)
                if (cover == null) {
                    val nonBlack = scene.any { it > 24 }
                    if (nonBlack || fallbackCover == null) {
                        val size = fitSize(frame, 720, 1280)
                        val bytes = jpeg(frame, null, size.first, size.second, paint)
                        if (nonBlack) {
                            cover = writeCoverFrame(bytes, files)
                            fallbackCover = null
                        } else fallbackCover = bytes
                    }
                }
                val change = previousScene?.let { VisualGridPlanner.difference(it, scene) } ?: 0.0
                previousScene = scene
                if (changes.isEmpty() || change >= 2.0) {
                    changes += VisualGridPlanner.Change(index, change)
                    val selected = panoramaPick(changes)
                    if (index in selected) {
                        panoramas.keys.retainAll(selected.toSet())
                        val size = fitSize(frame, CELL, 1536)
                        panoramas[index] = jpeg(frame, null, size.first, size.second, paint)
                    }
                }
            } finally {
                frame.recycle()
            }
        }
        check(panoramas.isNotEmpty()) { "视频未能解码出有效画面" }
        val selected = panoramaPick(changes).map { panoramas.getValue(it) }
        val first = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(selected.first(), 0, selected.first().size, first)
        require(first.outWidth > 0 && first.outHeight > 0)
        var start = 0
        val gridPlan = if (visualPrimary) VisualGridPlanner::visualPrimaryPanoramaGrids else VisualGridPlanner::panoramaGrids
        val anchors = gridPlan(selected.size).map { grid ->
            val width = WIDTH / grid.columns
            val height = (width * first.outHeight.toFloat() / first.outWidth).roundToInt().coerceIn(1, 1536)
            val output = gridFile(selected.subList(start, start + grid.count), grid.columns, grid.rows,
                width, height, paint, files)
            start += grid.count
            output
        }
        val walls = strips.chunked(24).map { page -> gridFile(page, 2, (page.size + 1) / 2, CELL, stripHeight, paint, files) }
        return SlicedMediaPayload(walls, anchors, ((duration + 999) / 1000).toInt(), (cover ?: fallbackCover?.let { writeCoverFrame(it, files) })?.absolutePath)
    }

    private fun writeCoverFrame(bytes: ByteArray, temporary: MutableList<File>): File =
        File.createTempFile("distill-cover-", ".jpg", context.cacheDir)
            .also { temporary.add(it); it.writeBytes(bytes) }

    private fun signature(frame: Bitmap, source: Rect?, width: Int, height: Int, paint: Paint): IntArray =
        withBitmap(width, height) { bitmap ->
            Canvas(bitmap).drawBitmap(frame, source, Rect(0, 0, width, height), paint)
            IntArray(width * height).also { pixels ->
                bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                for (i in pixels.indices) {
                    val color = pixels[i]
                    pixels[i] = (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
                }
            }
        }

    private fun jpeg(frame: Bitmap, source: Rect?, width: Int, height: Int, paint: Paint): ByteArray =
        withBitmap(width, height) { bitmap ->
            Canvas(bitmap).drawBitmap(frame, source, Rect(0, 0, width, height), paint)
            ByteArrayOutputStream().use {
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it))
                it.toByteArray()
            }
        }

    private suspend fun gridFile(
        images: List<ByteArray>, columns: Int, rows: Int, width: Int, height: Int, paint: Paint, files: MutableList<File>,
    ): String = withBitmap(columns * width, rows * height, Bitmap.Config.RGB_565) { bitmap ->
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.rgb(24, 24, 24))
        images.forEachIndexed { index, bytes ->
            currentCoroutineContext().ensureActive()
            val cell = Rect(index % columns * width, index / columns * height,
                (index % columns + 1) * width, (index / columns + 1) * height)
            val image = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
            try {
                canvas.drawBitmap(image, null, fitInside(image, cell), paint)
            } finally {
                image.recycle()
            }
        }
        val file = File.createTempFile("distill-visual-", ".jpg", context.cacheDir).also { files.add(it) }
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it)) }
        file.absolutePath
    }

    private fun fitSize(frame: Bitmap, width: Int, height: Int): Pair<Int, Int> {
        val scale = minOf(1f, width.toFloat() / frame.width, height.toFloat() / frame.height)
        return (frame.width * scale).roundToInt().coerceAtLeast(1) to (frame.height * scale).roundToInt().coerceAtLeast(1)
    }

    private fun MediaMetadataRetriever.number(key: Int): Int = extractMetadata(key)?.toIntOrNull() ?: 0

    private inline fun <T> withBitmap(width: Int, height: Int, config: Bitmap.Config = Bitmap.Config.ARGB_8888,
        use: (Bitmap) -> T): T {
        val bitmap = Bitmap.createBitmap(width, height, config)
        return try { use(bitmap) } finally { bitmap.recycle() }
    }

    companion object {
        internal const val MAX_CACHE_BYTES = 35 * 1024 * 1024
        private const val WIDTH = 1536
        private const val CELL = WIDTH / 2
    }
}
