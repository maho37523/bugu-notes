package com.dspro.android.media

import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.network.SocialPlatform

/** Douyin / XHS link videos must complete ASR (or reuse cache) before main distillation. */
internal object SpeechFirstVideoPolicy {
    val platforms = setOf(SocialPlatform.DOUYIN, SocialPlatform.XHS)

    fun applies(platform: SocialPlatform?, resolved: ResolvedMedia): Boolean =
        platform in platforms && resolved.mediaType == ResolvedMediaType.VIDEO

    fun allowsSilentVisualDistill(transcriptError: LocalTranscriptResult?): Boolean =
        transcriptError === LocalTranscriptResult.NoAudioTrack

    fun asrOutcomeFailure(platform: SocialPlatform?, transcriptError: LocalTranscriptResult?, hasVideoSource: Boolean): String? {
        if (transcriptError is LocalTranscriptResult.Error) return null
        return when (transcriptError) {
            null -> when {
                !hasVideoSource -> "${platform?.label ?: "视频"}：未解析到可下载视频，不能跳过音频转写"
                else -> "${platform?.label ?: "视频"}：未完成音频转写，不能仅凭画面或简介整理"
            }
            is LocalTranscriptResult.Ready -> {
                if (DistillContentContract.substantialSpeech(transcriptError.text)) return null
                "${platform?.label ?: "视频"}：转写稿不足以整理视频内容"
            }
            LocalTranscriptResult.NoAudioTrack -> null
            LocalTranscriptResult.Empty ->
                "${platform?.label ?: "视频"}：未识别到可转写语音，不能替代音频转写"
            LocalTranscriptResult.ModelNotInstalled, LocalTranscriptResult.Unavailable -> null
            is LocalTranscriptResult.Error -> null
        }
    }

    fun blocksVisualBypass(
        platform: SocialPlatform?,
        resolved: ResolvedMedia,
        transcriptError: LocalTranscriptResult?,
    ): String? {
        if (!applies(platform, resolved)) return null
        if (allowsSilentVisualDistill(transcriptError)) return null
        return asrOutcomeFailure(platform, transcriptError, hasVideoSource = resolved.video != null)
    }
}