package com.dspro.android.media

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.data.notes.DistillUnitProgressReporter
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
    suspend fun extract(
        source: String,
        hourlyStamps: Boolean,
        onProgress: (DistillProgress) -> Unit = {},
    ): List<File> {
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
                    val batches = SpeakerAnchorSampling.times(duration).chunked(4)
                    val reporter = DistillUnitProgressReporter(DistillStage.EXTRACTING_VISUAL_ANCHORS, onProgress)
                    batches.forEachIndexed { index, times ->
                        drawSpeakerAnchorSheet(context, reader, times, if (hourlyStamps) 3_600_000 else 0, files)
                        reporter.emit(index + 1, batches.size.coerceAtLeast(1), index == batches.lastIndex)
                    }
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
}