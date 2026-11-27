package com.dspro.android.media

import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.network.SocialPlatform
import java.util.Locale
import org.json.JSONObject

/** Gates main-distill inputs so title, description or share text cannot pass for speech-first video. */
internal object DistillContentContract {
    fun substantialSpeech(value: String): Boolean =
        DistillMediaRouting.effectiveCharCount(value) >= VisualPrimaryPolicy.MIN_EFFECTIVE_CHARS

    fun directPayloadIsVideoPost(direct: DirectMediaPayload): Boolean = direct.pageExtractJson?.let { json ->
        runCatching {
            when (JSONObject(json).optString("noteType").trim().lowercase(Locale.ROOT)) {
                "normal" -> false
                "video" -> true
                else -> JSONObject(json).optBoolean("isVideoPost")
            }
        }.getOrDefault(false)
    } ?: false
    private val speechFirstVideo = setOf(SocialPlatform.DOUYIN, SocialPlatform.XHS)

    fun visualDistillFailure(
        platform: SocialPlatform?,
        resolved: ResolvedMedia,
        transcriptError: LocalTranscriptResult?,
        visualPrimary: Boolean,
        frameCount: Int,
        hasCollagePreview: Boolean,
    ): String? {
        if (resolved.mediaType == ResolvedMediaType.IMAGE_POST) {
            if (platform == SocialPlatform.DOUYIN && resolved.imageUrls.isEmpty() &&
                !XhsPostClassifier.hasSubstantialText(resolved.title, resolved.pageText, minChars = 48)
            ) {
                return "抖音：仅有标题或简介，不能生成笔记"
            }
            return null
        }
        if (resolved.mediaType != ResolvedMediaType.VIDEO || platform !in speechFirstVideo) return null
        if (frameCount == 0 && !hasCollagePreview) return null
        if (transcriptError is LocalTranscriptResult.Error) return null
        val transcript = (transcriptError as? LocalTranscriptResult.Ready)?.text.orEmpty()
        if (visualPrimary) {
            return if (frameCount > 0 || hasCollagePreview) null
            else "视频无有效口播且无可用画面，不能生成笔记"
        }
        if (VisualPrimaryPolicy.effectiveCharCount(transcript) >= VisualPrimaryPolicy.MIN_EFFECTIVE_CHARS) return null
        if (transcriptError == null) {
            return "${platform?.label ?: "视频"}：未完成音频转写，不能仅凭标题或简介整理"
        }
        return null
    }

    fun transcriptDistillFailure(transcript: String, soft: Boolean): String? {
        if (soft) return null
        if (substantialSpeech(transcript)) return null
        return "转写稿过短，不能生成视频笔记"
    }
}