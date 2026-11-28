package com.dspro.android.media.asr

import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage

internal data class CloudTranscriptLeg(
    val localResult: LocalTranscriptResult? = null,
    val cloudFailure: LocalTranscriptResult? = null,
    val fallback: Boolean = false,
)

internal suspend fun runCloudTranscriptLeg(
    config: CloudAsrConfig,
    source: String,
    resumeKey: String?,
    progress: (DistillProgress) -> Unit,
    cloud: suspend (CloudAsrConfig, String, String?, (CloudAsrProgress) -> Unit) -> LocalTranscriptResult,
): CloudTranscriptLeg {
    progress(DistillProgress(DistillStage.TRANSCRIBING_CLOUD))
    val result = cloud(config, source, resumeKey) { update ->
        progress(
            DistillProgress(
                stage = DistillStage.TRANSCRIBING_CLOUD,
                processedMs = update.processedMs,
                totalMs = update.totalMs,
                parallelism = update.parallelism,
                estimatedTotal = update.estimatedTotal,
                completedChunks = update.completedChunks,
                totalChunks = update.totalChunks,
                cloudPhase = update.phase,
                cloudDetail = update.detail,
            ),
        )
    }
    return when (result) {
        is LocalTranscriptResult.Error, LocalTranscriptResult.Unavailable -> {
            if (!config.fallback) CloudTranscriptLeg(cloudFailure = result)
            else {
                progress(
                    DistillProgress(
                        stage = DistillStage.TRANSCRIBING_LOCAL,
                        fallback = true,
                        cloudDetail = "云端转写失败，已切换本地转写…",
                    ),
                )
                CloudTranscriptLeg(cloudFailure = result, fallback = true)
            }
        }
        else -> CloudTranscriptLeg(localResult = result)
    }
}