package com.dspro.android.ai

import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage

internal fun reportChaosStage(stage: DistillStage, onStage: (DistillStage) -> Unit, onProgress: (DistillProgress) -> Unit) {
    onStage(stage)
    onProgress(DistillProgress(stage))
}

internal suspend fun relayDistillStages(
    onStage: (DistillStage) -> Unit,
    onProgress: (DistillProgress) -> Unit,
    run: suspend (relayStage: (DistillStage) -> Unit, relayProgress: (DistillProgress) -> Unit) -> ChaosDistillResult,
): ChaosDistillResult {
    var activeStage: DistillStage? = null
    return run(
        { stage ->
            activeStage = stage
            onStage(stage)
        },
        { progress ->
            if (progress.stage != activeStage) {
                activeStage = progress.stage
                onStage(progress.stage)
            }
            onProgress(progress)
        },
    )
}