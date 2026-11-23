package com.dspro.android.domain.media

internal fun interface TranscriptProvider {
    suspend fun fetch(url: String): SoftTranscriptResult
}

internal enum class SoftTranscriptFailureCode {
    NETWORK_ERROR,
    BOT_CHECK,
    UNPLAYABLE,
    NO_SUBTITLE_OR_STREAM,
}

internal data class SoftTranscriptResult(
    val transcript: String = "",
    val title: String = "",
    val pageText: String = "",
    val coverUrl: String? = null,
    val video: MediaSource? = null,
    val audio: MediaSource? = null,
    val failureReason: String? = null,
    val failureCode: SoftTranscriptFailureCode? = null,
) {
    fun hasMediaOrTranscript() = transcript.isNotBlank() || audio != null || video != null

    fun userFacingFailure(): String? {
        if (hasMediaOrTranscript()) return null
        val reason = failureReason?.trim().orEmpty()
        return when (failureCode) {
            SoftTranscriptFailureCode.NETWORK_ERROR ->
                "YouTube 连接失败或代理超时${reason.takeIf { it.isNotBlank() }?.let { "（$it）" }.orEmpty()}，请检查代理节点"
            SoftTranscriptFailureCode.BOT_CHECK ->
                "YouTube 触发当前代理节点人机验证（IP 受限），请切换干净代理节点，或点击导入本地视频"
            SoftTranscriptFailureCode.UNPLAYABLE ->
                reason.ifBlank { "该视频无法播放（可能已下架、设为私密或受地区限制）" }
            SoftTranscriptFailureCode.NO_SUBTITLE_OR_STREAM ->
                reason.ifBlank { "该视频无可用字幕且流地址受限，可尝试切换节点或直接导入本地视频" }
            null -> if (reason.isNotBlank()) reason else null
        }
    }
}
