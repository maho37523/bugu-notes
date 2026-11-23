package com.dspro.android.media.asr

internal object AsrProgressFormatter {
    fun formatDuration(ms: Long): String {
        val safe = if (ms < 0) 0L else ms
        val totalSeconds = safe / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format("%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    fun progressPercent(processedMs: Long?, totalMs: Long?, estimatedTotal: Boolean, capBelowComplete: Boolean = true): Int? {
        val processed = processedMs ?: return null
        val total = totalMs?.takeIf { it > 0 } ?: return null
        val raw = (processed * 100.0 / total).toInt()
        val capped = if (capBelowComplete && estimatedTotal) raw.coerceIn(0, 99) else raw.coerceIn(0, 100)
        return capped
    }

    fun formatCloudLabel(
        processedMs: Long?,
        totalMs: Long?,
        parallelism: Int?,
        estimatedTotal: Boolean,
        completedChunks: Int? = null,
        totalChunks: Int? = null,
        phase: CloudAsrPhase? = null,
        detail: String? = null,
    ): String = buildString {
        when (phase) {
            CloudAsrPhase.SLICING -> append(detail ?: "音频切片中")
            CloudAsrPhase.RETRYING -> append(detail ?: "云端转写重试中")
            CloudAsrPhase.COMPLETED -> append("云端转写完成")
            else -> {
                val chunkLabel = if (completedChunks != null && totalChunks != null && totalChunks > 0) {
                    "$completedChunks/$totalChunks 段"
                } else null
                append("云端转写")
                chunkLabel?.let { append(' ').append(it) } ?: append("中")
            }
        }
        detail?.takeIf { phase != CloudAsrPhase.RETRYING && phase != CloudAsrPhase.SLICING }?.let {
            append(" · ").append(it)
        }
        if (phase == CloudAsrPhase.UPLOADING || phase == CloudAsrPhase.COMPLETED || phase == null) {
            val percent = progressPercent(processedMs, totalMs, estimatedTotal)
            percent?.let { append(' ').append(it).append('%') }
            processedMs?.coerceAtLeast(0)?.let { processed ->
                if (totalMs?.takeIf { it > 0 } != null) {
                    append(" · 已处理 ").append(formatDuration(processed))
                    append(" / ").append(formatDuration(totalMs))
                }
            }
        }
        parallelism?.let { append("（").append(it).append(" 路并行）") }
        if (!endsWith('…')) append('…')
    }

    /**
     * Merges out-of-order chunk completion into monotonic processed duration.
     */
    fun monotonicProcessed(
        previousMs: Long,
        completedChunks: Map<Int, Mp3SliceChunk>,
        fallbackIndexProgress: Int?,
        fallbackChunkMs: Long?,
    ): Long {
        if (completedChunks.isNotEmpty()) {
            val summed = completedChunks.values.sumOf { (it.endMs - it.startMs).toLong() }
            return maxOf(previousMs, summed)
        }
        if (fallbackIndexProgress != null && fallbackChunkMs != null && fallbackChunkMs > 0) {
            return maxOf(previousMs, fallbackIndexProgress * fallbackChunkMs)
        }
        return previousMs
    }

    fun containsChunkFraction(text: String): Boolean = CHUNK_FRACTION.containsMatchIn(text)

    fun formatModelDownloadLabel(bytes: Long, totalBytes: Long): String {
        val total = totalBytes.coerceAtLeast(1)
        val percent = (bytes * 100.0 / total).toInt().coerceIn(0, 100)
        val downloadedMb = String.format("%.1f MB", bytes / 1_000_000.0)
        return "下载中 $percent% · 已下载 $downloadedMb"
    }

    private val CHUNK_FRACTION = Regex("""\d+/\d+""")

    internal fun retryDetail(
        status: Int,
        waitMs: Long,
        completed: Int,
        total: Int?,
        activeIndex: Int = completed + 1,
    ): String {
        val chunk = total?.let { "$activeIndex/$it 段" } ?: "$activeIndex 段"
        val prefix = when (status) {
            429 -> "云端限流 (429)"
            else -> "云端繁忙 ($status)"
        }
        return "$prefix，${waitMs / 1000} 秒后重试（$chunk）"
    }

    internal fun uploadWaitDetail(completed: Int, total: Int?, waitedSec: Int, activeIndex: Int): String {
        val chunk = total?.let { "$activeIndex/$it" } ?: "$activeIndex"
        return if (completed == 0) "云端转写中（$chunk 段 · 已等待 ${waitedSec}s）"
        else "云端转写 $chunk 段 · 等待返回 ${waitedSec}s"
    }
}