package com.dspro.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import com.dspro.android.media.asr.SenseVoiceTextCleaner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

internal object SpeakerAnchorSampling {
    fun times(durationMs: Long): List<Long> {
        if (durationMs < 2000) return emptyList()
        val start = 1000L
        val end = durationMs - 1000
        if (durationMs < 60_000) return (0..3).map { start + (end - start) * it / 3 }.distinct()
        val intro = minOf(durationMs / 5, 180_000)
        val opening = (0..2).map { start + (intro - start) * it / 2 }
        val later = (1..5).map { intro + (end - intro) * it / 5 }
        return (opening + later).distinct()
    }
}

internal class SpeakerAnchorFrameExtractor(private val context: Context) {
    suspend fun extract(source: String, hourlyStamps: Boolean): List<File> {
        val files = mutableListOf<File>()
        var complete = false
        try {
            withContext(Dispatchers.IO) {
                val uri = Uri.parse(source)
                require(uri.scheme in setOf("file", "content"))
                val reader = MediaMetadataRetriever()
                try {
                    if (uri.scheme == "file") reader.setDataSource(requireNotNull(uri.path)) else reader.setDataSource(context, uri)
                    val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
                    for (times in SpeakerAnchorSampling.times(duration).chunked(4)) drawSheet(reader, times, if (hourlyStamps) 3_600_000 else 0, files)
                } finally {
                    reader.release()
                }
            }
            complete = true
            return files
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            return emptyList()
        } catch (_: OutOfMemoryError) {
            return emptyList()
        } finally {
            if (!complete) files.forEach { it.delete() }
        }
    }

    private suspend fun drawSheet(reader: MediaMetadataRetriever, times: List<Long>, duration: Long, files: MutableList<File>) {
        val sheet = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.BLACK)
        val framePaint = Paint(Paint.FILTER_BITMAP_FLAG)
        val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 25f; typeface = Typeface.DEFAULT_BOLD }
        var drawn = 0
        try {
            for ((index, time) in times.withIndex()) {
                currentCoroutineContext().ensureActive()
                val frame = if (Build.VERSION.SDK_INT >= 27) {
                    reader.getScaledFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST, 640, 360)
                } else reader.getFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                if (frame == null) continue
                try {
                    val x = (index % 2 * 640).toFloat()
                    val y = (index / 2 * 360).toFloat()
                    val scale = minOf(640f / frame.width, 360f / frame.height)
                    val left = x + (640 - frame.width * scale) / 2
                    val top = y + (360 - frame.height * scale) / 2
                    canvas.drawBitmap(frame, null, RectF(left, top, left + frame.width * scale, top + frame.height * scale), framePaint)
                    val stamp = SenseVoiceTextCleaner.timestamp(time, duration)
                    label.color = 0xdd151515.toInt()
                    canvas.drawRoundRect(x + 12, y + 12, x + 36 + label.measureText(stamp), y + 55, 16f, 16f, label)
                    label.color = Color.WHITE
                    canvas.drawText(stamp, x + 24, y + 42, label)
                    drawn++
                } finally {
                    frame.recycle()
                }
            }
            if (drawn == 0) return
            val file = File.createTempFile("speaker-anchors-", ".jpg", context.cacheDir)
            files.add(file)
            file.outputStream().use { check(sheet.compress(Bitmap.CompressFormat.JPEG, 80, it)) }
        } finally {
            sheet.recycle()
        }
    }
}
