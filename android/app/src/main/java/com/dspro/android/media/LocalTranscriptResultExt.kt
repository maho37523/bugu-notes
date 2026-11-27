package com.dspro.android.media

import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.media.asr.MODEL_REQUIRED_MESSAGE

internal fun LocalTranscriptResult.toDistillFailure(): ChaosDistillResult.Failed = ChaosDistillResult.Failed(
    when (this) {
        LocalTranscriptResult.ModelNotInstalled -> MODEL_REQUIRED_MESSAGE
        LocalTranscriptResult.NoAudioTrack -> "文件中未找到音轨"
        LocalTranscriptResult.Empty -> "未识别到可转写的语音"
        is LocalTranscriptResult.Error -> message
        else -> "无法解码或转写此音频，请检查原文件和语音转写设置"
    },
)