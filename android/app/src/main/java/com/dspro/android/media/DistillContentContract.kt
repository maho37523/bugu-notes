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

    fun transcriptDistillFailure(transcript: String, soft: Boolean): String? {
        if (soft) return null
        if (substantialSpeech(transcript)) return null
        return "转写稿过短，不能生成视频笔记"
    }

    fun visualDistillFailure(
        platform: SocialPlatform?,
        resolved: ResolvedMedia,
        transcriptError: LocalTranscriptResult?,
        @Suppress("UNUSED_PARAMETER") visualPrimary: Boolean,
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
        SpeechFirstVideoPolicy.blocksVisualBypass(platform, resolved, transcriptError)?.let { return it }
        if (resolved.mediaType != ResolvedMediaType.VIDEO) return null
        if (SpeechFirstVideoPolicy.applies(platform, resolved) && SpeechFirstVideoPolicy.allowsSilentVisualDistill(transcriptError)) {
            return if (frameCount > 0 || hasCollagePreview) null
            else "视频未检测到音轨且无可用画面，不能生成笔记"
        }
        return null
    }
}