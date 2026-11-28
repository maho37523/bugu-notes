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
    val unitCompleted: Int? = null,
    val unitTotal: Int? = null,
    val stageStartedAtMs: Long = 0L,
) {
    val percent: Int? get() = DistillProgressSupport.percent(this)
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
        DistillStage.EXTRACTING_MEDIA -> unitLabel("正在读取字幕与画面", unitCompleted, unitTotal, cloudDetail)
        DistillStage.EXTRACTING_VISUAL_ANCHORS -> unitLabel("正在对齐画面人物", unitCompleted, unitTotal, cloudDetail)
        DistillStage.DISTILLING -> unitLabel(stage.label.removeSuffix("…"), unitCompleted, unitTotal, cloudDetail)
        else -> stage.label
    }

    private fun unitLabel(prefix: String, completed: Int?, total: Int?, detail: String?): String {
        detail?.takeIf { it.isNotBlank() }?.let { return "$it…" }
        val progress = when {
            completed != null && total != null && total > 0 -> " $completed/$total"
            percent != null -> " $percent%"
            else -> ""
        }
        return "$prefix$progress…"
    }
}