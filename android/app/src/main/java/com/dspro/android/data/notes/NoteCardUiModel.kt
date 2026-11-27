package com.dspro.android.data.notes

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