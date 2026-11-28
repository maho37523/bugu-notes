package com.dspro.android.media

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.net.HttpURLConnection

internal suspend fun downloadMediaBody(
    response: HttpURLConnection, file: File, limit: Long,
    progress: (MediaDownloadProgress) -> Unit = {},
    legacyPercent: (Int?) -> Unit = {},
    availableBytes: Long = limit,
) {
    val length = response.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
    MediaDownloadBudget.preflight(length, limit, availableBytes)?.let { check(false) { it } }
    val context = currentCoroutineContext()
    response.inputStream.use { input ->
        file.outputStream().buffered().use { output ->
            val buffer = ByteArray(64 * 1024)
            var bytes = 0L
            var previousPercent = -1
            var smoothedBps = 0.0
            var lastEmitMs = 0L
            val started = System.nanoTime()
            while (true) {
                context.ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                bytes += count
                check(bytes <= limit) { MediaDownloadBudget.overLimitDuringDownload(bytes, limit, availableBytes) }
                output.write(buffer, 0, count)
                val elapsedSec = (System.nanoTime() - started).coerceAtLeast(1L) / 1_000_000_000.0
                val instantBps = bytes / elapsedSec
                smoothedBps = if (smoothedBps <= 0) instantBps else smoothedBps * 0.75 + instantBps * 0.25
                val eta = length?.takeIf { smoothedBps > 32 }?.let {
                    ((it - bytes) / smoothedBps).toLong().coerceAtLeast(0)
                }
                val nowMs = System.currentTimeMillis()
                val percent = length?.let { (bytes * 100 / it).toInt().coerceAtMost(100) }
                val shouldEmit = nowMs - lastEmitMs >= 250 || percent != null && percent != previousPercent
                if (shouldEmit) {
                    lastEmitMs = nowMs
                    progress(
                        MediaDownloadProgress(
                            bytesRead = bytes,
                            totalBytes = length,
                            bytesPerSecond = smoothedBps.toLong(),
                            etaSeconds = eta,
                        ),
                    )
                    percent?.let {
                        if (it != previousPercent) {
                            previousPercent = it
                            legacyPercent(it)
                        }
                    }
                }
            }
            check(bytes > 0 && (length == null || length == bytes)) { "媒体下载不完整，请重试" }
            progress(
                MediaDownloadProgress(
                    bytesRead = bytes,
                    totalBytes = length ?: bytes,
                    bytesPerSecond = smoothedBps.toLong(),
                    etaSeconds = 0,
                ),
            )
            length?.let { legacyPercent(100) }
        }
    }
}