package com.dspro.android.media

import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage
import kotlin.math.max
import kotlin.math.roundToInt

internal data class MediaDownloadProgress(
    val bytesRead: Long,
    val totalBytes: Long?,
    val bytesPerSecond: Long,
    val etaSeconds: Long?,
) {
    fun toDistillProgress(stageDetail: String): DistillProgress {
        val percent = totalBytes?.takeIf { it > 0 }?.let { (bytesRead * 100 / it).toInt().coerceIn(0, 100) }
        return DistillProgress(
            stage = DistillStage.DOWNLOADING_AUDIO,
            downloadPercent = percent,
            downloadBytesRead = bytesRead,
            downloadTotalBytes = totalBytes,
            downloadBytesPerSecond = bytesPerSecond.takeIf { it > 0 },
            downloadEtaSeconds = etaSeconds,
            cloudDetail = stageDetail,
        )
    }
}

internal object MediaDownloadProgressFormatter {
    fun formatLabel(
        stageDetail: String,
        downloadPercent: Int?,
        bytesRead: Long?,
        totalBytes: Long?,
        bytesPerSecond: Long?,
        etaSeconds: Long?,
    ): String {
        val speed = bytesPerSecond?.takeIf { it > 0 }?.let { formatRate(it) }
        val eta = etaSeconds?.takeIf { it > 0 && it < 86_400 }?.let { formatEta(it) }
        return when {
            downloadPercent != null && totalBytes != null && totalBytes > 0 ->
                "$stageDetail $downloadPercent%（${formatBytes(bytesRead ?: 0)}/${formatBytes(totalBytes)}${
                    speed?.let { " · $it" }.orEmpty()
                }${eta?.let { " · 约$it" }.orEmpty()}）"
            bytesRead != null && bytesRead > 0 ->
                "$stageDetail 已下${formatBytes(bytesRead)}${
                    speed?.let { " · $it" }.orEmpty()
                }${eta?.let { " · 约$it" }.orEmpty()}"
            downloadPercent != null -> "$stageDetail $downloadPercent%"
            else -> stageDetail
        } + "…"
    }

    private fun formatBytes(bytes: Long): String = when {
        bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1_000_000_000.0)
        bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
        bytes >= 1_000 -> "%.0f KB".format(bytes / 1_000.0)
        else -> "$bytes B"
    }

    private fun formatRate(bytesPerSecond: Long): String {
        val mbps = bytesPerSecond / 1_000_000.0
        return if (mbps >= 0.1) "%.1f MB/s".format(mbps) else "%.0f KB/s".format(bytesPerSecond / 1_000.0)
    }

    private fun formatEta(seconds: Long): String {
        val minutes = seconds / 60
        val remain = seconds % 60
        return if (minutes > 0) "${minutes}分${remain}秒" else "${max(1, remain)}秒"
    }
}