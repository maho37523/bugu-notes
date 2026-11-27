package com.dspro.android.media

import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.net.HttpURLConnection

internal object MediaDownloadBudget {
    const val TRANSCRIPT_VOLUME_RESERVE_BYTES = 150_000_000L
    const val TRANSCRIPT_ABSOLUTE_MAX_BYTES = 1_500_000_000L

    fun volumeStatFs(directory: File): StatFs = StatFs(directory.absolutePath)

    fun transcriptByteLimit(directory: File): Long {
        val available = volumeStatFs(directory).availableBytes
        val budget = available - TRANSCRIPT_VOLUME_RESERVE_BYTES
        return minOf(budget.coerceAtLeast(0), TRANSCRIPT_ABSOLUTE_MAX_BYTES)
    }

    fun transcriptByteLimit(context: Context): Long = transcriptByteLimit(context.cacheDir)

    fun preflight(contentLength: Long?, limit: Long, available: Long): String? {
        if (limit <= 0) {
            return "设备存储空间不足（可用 ${formatBytes(available)}，需预留 ${formatBytes(TRANSCRIPT_VOLUME_RESERVE_BYTES)}）"
        }
        val declared = contentLength?.takeIf { it > 0 } ?: return null
        if (declared > limit) {
            return "媒体体积 ${formatBytes(declared)} 超过本次下载上限 ${formatBytes(limit)}"
        }
        return null
    }

    fun overLimitDuringDownload(bytesRead: Long, limit: Long, available: Long): String =
        if (limit <= 0) {
            "设备存储空间不足（可用 ${formatBytes(available)}）"
        } else {
            "媒体体积 ${formatBytes(bytesRead)} 超过本次下载上限 ${formatBytes(limit)}"
        }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "${bytes / 1_000_000_000} GB"
        bytes >= 1_000_000 -> "${bytes / 1_000_000} MB"
        bytes >= 1_000 -> "${bytes / 1_000} KB"
        else -> "$bytes B"
    }
}

internal suspend fun downloadMediaBody(
    response: HttpURLConnection, file: File, limit: Long,
    progress: (Int?) -> Unit = {}, availableBytes: Long = limit,
) {
    val length = response.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
    MediaDownloadBudget.preflight(length, limit, availableBytes)?.let { check(false) { it } }
    val context = currentCoroutineContext()
    response.inputStream.use { input ->
        file.outputStream().buffered().use { output ->
            val buffer = ByteArray(64 * 1024)
            var bytes = 0L
            var previousPercent = -1
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                check(bytes <= limit) { MediaDownloadBudget.overLimitDuringDownload(bytes, limit, availableBytes) }
                output.write(buffer, 0, count)
                length?.let {
                    val percent = (bytes * 100 / it).toInt().coerceAtMost(100)
                    if (percent != previousPercent) {
                        previousPercent = percent
                        progress(percent)
                    }
                }
            }
            check(bytes > 0 && (length == null || length == bytes)) { "媒体下载不完整，请重试" }
        }
    }
}