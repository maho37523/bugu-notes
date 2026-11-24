package com.dspro.android.media.asr

internal object AsrProgressFormatter {
    const val RETRY_TIMEOUT_STATUS = -1

    fun formatDuration(ms: Long): String {
        val totalSeconds = ms.coerceAtLeast(0) / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) String.format("%02d:%02d:%02d", hours, minutes, seconds)
        else String.format("%02d:%02d", minutes, seconds)
    }

    fun progressPercent(processedMs: Long?, totalMs: Long?, estimatedTotal: Boolean, capBelowComplete: Boolean = true): Int? {
        val processed = processedMs ?: return null
        val total = totalMs?.takeIf { it > 0 } ?: return null
        val raw = (processed * 100.0 / total).toInt()
        return if (capBelowComplete && estimatedTotal) raw.coerceIn(0, 99) else raw.coerceIn(0, 100)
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
    ): String {
        when (phase) {
            CloudAsrPhase.SLICING -> return detail ?: "无损提取音轨中…"
            CloudAsrPhase.RETRYING -> return detail ?: "云端转写重试中"
            CloudAsrPhase.COMPLETED -> return "云端转写完成"
            else -> Unit
        }
        val processed = processedMs?.coerceAtLeast(0L) ?: 0L
        val completed = completedChunks ?: 0
        if (completed <= 0 && processed <= 0L) {
            return when {
                detail != null && totalChunks != null && totalChunks > 0 -> "云端转写 0/$totalChunks · $detail"
                totalChunks != null && totalChunks > 0 -> "云端转写 0/$totalChunks"
                else -> "云端转写中"
            }
        }
        val total = totalMs?.takeIf { it > 0 }
        if (total != null) {
            val pct = progressPercent(processed, total, estimatedTotal)?.coerceIn(0, 99) ?: 0
            val heartbeat = detail?.takeIf { it.contains("已等待") }
            return if (heartbeat != null) "云端转写 $pct% · $heartbeat"
            else "云端转写 $pct% · ${formatDuration(processed)}/${formatDuration(total)}"
        }
        val base = if (totalChunks != null && totalChunks > 0) "云端转写 $completed/$totalChunks 段" else "云端转写中"
        return if (detail != null) "$base · $detail" else base
    }

    fun monotonicProcessed(
        previousMs: Long,
        completedChunks: Map<Int, Mp3SliceChunk>,
        fallbackIndexProgress: Int?,
        fallbackChunkMs: Long?,
    ): Long {
        if (completedChunks.isNotEmpty()) {
            return maxOf(previousMs, completedChunks.values.sumOf { (it.endMs - it.startMs).toLong() })
        }
        if (fallbackIndexProgress != null && fallbackChunkMs != null && fallbackChunkMs > 0) {
            return maxOf(previousMs, fallbackIndexProgress * fallbackChunkMs)
        }
        return previousMs
    }

    fun containsChunkFraction(text: String): Boolean = CHUNK_FRACTION.containsMatchIn(text)

    fun formatModelDownloadLabel(bytes: Long, totalBytes: Long): String {
        val percent = (bytes * 100.0 / totalBytes.coerceAtLeast(1)).toInt().coerceIn(0, 100)
        return "下载中 $percent% · 已下载 ${String.format("%.1f MB", bytes / 1_000_000.0)}"
    }

    private val CHUNK_FRACTION = Regex("""\d+/\d+""")

    fun timeoutRetryDetail(waitMs: Long): String = "请求超时，${waitMs / 1000}s 后重试"

    internal fun retryDetail(status: Int, waitMs: Long, completed: Int, total: Int?, activeIndex: Int = completed + 1): String {
        val chunk = total?.let { "$activeIndex/$it 段" } ?: "$activeIndex 段"
        val prefix = when (status) {
            429 -> "云端限流 (429)"
            500 -> "服务暂不可用 (500)"
            else -> "云端繁忙 ($status)"
        }
        return "$prefix，${waitMs / 1000}s 后重试（$chunk）"
    }

    internal fun uploadRetryDetail(status: Int, waitMs: Long, completed: Int, total: Int?, activeIndex: Int = completed + 1) =
        if (status == RETRY_TIMEOUT_STATUS) timeoutRetryDetail(waitMs) else retryDetail(status, waitMs, completed, total, activeIndex)

    internal fun uploadWaitDetail(waitedSec: Int) = "已等待 ${waitedSec}s"

    internal fun uploadWaitDetail(completed: Int, total: Int?, waitedSec: Int, activeIndex: Int) =
        uploadWaitDetail(waitedSec)
}