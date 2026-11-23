package com.dspro.android.media

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.net.HttpURLConnection

internal suspend fun downloadMediaBody(
    response: HttpURLConnection, file: File, limit: Long, progress: (Int?) -> Unit = {},
) {
    val length = response.getHeaderField("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
    check(limit > 0 && (length == null || length <= limit)) { "可用空间不足或媒体超过下载上限" }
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
                check(bytes <= limit) { "可用空间不足或媒体超过下载上限" }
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
