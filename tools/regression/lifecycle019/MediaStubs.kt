package com.dspro.android.media.asr

enum class CloudAsrPhase {
    IDLE,
}

object AsrProgressFormatter {
    fun progressPercent(processedMs: Long?, totalMs: Long?, estimatedTotal: Boolean): Int? = null

    fun formatCloudLabel(
        processedMs: Long?,
        totalMs: Long?,
        parallelism: Int?,
        estimatedTotal: Boolean,
        completedChunks: Int?,
        totalChunks: Int?,
        cloudPhase: CloudAsrPhase?,
        cloudDetail: String?,
    ): String = "云端转写中…"
}