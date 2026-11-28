package com.dspro.android.data.notes

import com.dspro.android.media.asr.CloudAsrPhase
import org.junit.Assert.*
import org.junit.Test

class DistillProgressSupportTest {
    @Test fun mergePreservesStageClockAcrossUpdates() {
        val first = DistillProgressSupport.merge(null, DistillProgress(DistillStage.PARSING_LINK), nowMs = 1_000L)
        val second = DistillProgressSupport.merge(
            first,
            DistillProgress(DistillStage.PARSING_LINK, downloadPercent = 12),
            nowMs = 5_000L,
        )
        assertEquals(1_000L, second.stageStartedAtMs)
        val nextStage = DistillProgressSupport.merge(
            second,
            DistillProgress(DistillStage.DOWNLOADING_AUDIO, downloadPercent = 30),
            nowMs = 9_000L,
        )
        assertEquals(9_000L, nextStage.stageStartedAtMs)
    }

    @Test fun unitStagesExposeDeterministicPercent() {
        val progress = DistillProgress(
            stage = DistillStage.EXTRACTING_MEDIA,
            unitCompleted = 3,
            unitTotal = 6,
        )
        assertEquals(50, DistillProgressSupport.percent(progress))
    }

    @Test fun indeterminateLabelAppendsElapsedWhenAppropriate() {
        val progress = DistillProgress(
            stage = DistillStage.QUEUED,
            stageStartedAtMs = 1_000L,
        )
        val label = DistillProgressSupport.formatActiveLabel(progress, DistillStage.QUEUED.label, nowMs = 6_500L)
        assertTrue(label.contains("已耗时 5s"))
    }

    @Test fun cloudSlicingUsesProcessedDurationWhenAvailable() {
        val progress = DistillProgress(
            stage = DistillStage.TRANSCRIBING_CLOUD,
            processedMs = 45_000,
            totalMs = 180_000,
            cloudPhase = CloudAsrPhase.SLICING,
        )
        assertEquals(25, DistillProgressSupport.percent(progress))
    }
}