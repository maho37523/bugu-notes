package com.dspro.android.data.notes

import com.dspro.android.media.MediaDownloadProgressFormatter
import com.dspro.android.media.asr.AsrProgressFormatter
import com.dspro.android.media.asr.CloudAsrPhase

internal data class DistillProgress(
    val stage: DistillStage,
    val processedMs: Long? = null,
    val totalMs: Long? = null,
    val downloadPercent: Int? = null,
    val downloadBytesRead: Long? = null,
    val downloadTotalBytes: Long? = null,
    val downloadBytesPerSecond: Long? = null,
    val downloadEtaSeconds: Long? = null,
    val localPercent: Int? = null,
    val fallback: Boolean = false,
    val parallelism: Int? = null,
    val estimatedTotal: Boolean = false,
    val completedChunks: Int? = null,
    val totalChunks: Int? = null,
    val cloudPhase: CloudAsrPhase? = null,
    val cloudDetail: String? = null,
) {
    val percent: Int? get() = when (stage) {
        DistillStage.DOWNLOADING_AUDIO -> downloadPercent
        DistillStage.TRANSCRIBING_LOCAL -> localPercent
        DistillStage.TRANSCRIBING_CLOUD -> AsrProgressFormatter.progressPercent(processedMs, totalMs, estimatedTotal)
        else -> null
    }
    val label: String get() = when (stage) {
        DistillStage.DOWNLOADING_AUDIO -> MediaDownloadProgressFormatter.formatLabel(
            cloudDetail ?: stage.label.removeSuffix("…"),
            downloadPercent,
            downloadBytesRead,
            downloadTotalBytes,
            downloadBytesPerSecond,
            downloadEtaSeconds,
        )
        DistillStage.TRANSCRIBING_CLOUD -> AsrProgressFormatter.formatCloudLabel(
            processedMs, totalMs, parallelism, estimatedTotal, completedChunks, totalChunks, cloudPhase, cloudDetail,
        )
        DistillStage.TRANSCRIBING_LOCAL -> when {
            fallback -> (cloudDetail ?: "云端转写失败，已切换本地转写") + (localPercent?.let { " $it%" } ?: "") + "…"
            else -> "本地离线转写中" + (localPercent?.let { " $it%" } ?: "") + "…"
        }
        else -> stage.label
    }
}