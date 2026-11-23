package com.dspro.android.data.notes

import com.dspro.android.media.asr.AsrProgressFormatter
import com.dspro.android.media.asr.CloudAsrPhase

internal enum class DistillStage(val label: String = "", val active: Boolean = false) {
    IDLE,
    QUEUED("排队等待中…", true),
    PARSING_LINK("正在识别链接…", true),
    EXTRACTING_MEDIA("正在读取字幕与画面…", true),
    DOWNLOADING_AUDIO("正在下载播客音频…", true),
    TRANSCRIBING_CLOUD("云端转写中…", true),
    TRANSCRIBING_LOCAL("本地离线转写中…", true),
    EXTRACTING_VISUAL_ANCHORS("正在对齐画面人物…", true),
    DISTILLING("AI 正在整理笔记…", true),
    NEEDS_WEB_EXTRACT,
    FAILED,
    DONE;

    companion object {
        fun fromStatus(status: String) = when (status) {
            "PENDING" -> PARSING_LINK
            NEEDS_FOREGROUND_EXTRACT -> NEEDS_WEB_EXTRACT
            "FAILED" -> FAILED
            "DONE" -> DONE
            else -> IDLE
        }
    }
}

internal data class DistillProgress(
    val stage: DistillStage,
    val processedMs: Long? = null,
    val totalMs: Long? = null,
    val downloadPercent: Int? = null,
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
        DistillStage.TRANSCRIBING_CLOUD -> AsrProgressFormatter.progressPercent(
            processedMs, totalMs, estimatedTotal,
        )
        else -> null
    }
    val label: String get() = when (stage) {
        DistillStage.DOWNLOADING_AUDIO -> downloadPercent?.let { "正在下载播客音频 $it%…" } ?: stage.label
        DistillStage.TRANSCRIBING_CLOUD -> AsrProgressFormatter.formatCloudLabel(
            processedMs, totalMs, parallelism, estimatedTotal,
            completedChunks, totalChunks, cloudPhase, cloudDetail,
        )
        DistillStage.TRANSCRIBING_LOCAL -> {
            val prefix = when {
                fallback -> cloudDetail ?: "云端转写失败，已切换本地转写"
                else -> "本地离线转写中"
            }
            prefix + (localPercent?.let { " $it%" } ?: "") + "…"
        }
        else -> stage.label
    }
}

internal data class NoteCardUiModel(
    val id: String,
    val title: String,
    val previewText: String,
    val coverImagePath: String?,
    val createdAt: Long,
    val stage: DistillStage,
    val error: String?,
    val sourceUrl: String?,
)

data class LibraryNoteRow(
    val id: String,
    val title: String,
    val folderId: String?,
    val archivedAt: Long?,
    val deletedAt: Long?,
)