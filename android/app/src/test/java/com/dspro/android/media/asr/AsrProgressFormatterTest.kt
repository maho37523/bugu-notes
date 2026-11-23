package com.dspro.android.media.asr

import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class AsrProgressFormatterTest {
    @Test fun modelDownloadLabelAvoidsChunkFraction() {
        val label = AsrProgressFormatter.formatModelDownloadLabel(42_000_000, 100_000_000)
        assertFalse(AsrProgressFormatter.containsChunkFraction(label))
        assertTrue(label.contains('%'))
    }

    @Test fun cloudLabelShowsChunkFractionAndRetryDetail() {
        val label = AsrProgressFormatter.formatCloudLabel(
            1_520_000, 3_600_000, 4, estimatedTotal = false,
            completedChunks = 2, totalChunks = 5, phase = CloudAsrPhase.UPLOADING,
        )
        assertTrue(AsrProgressFormatter.containsChunkFraction(label))
        assertTrue(label.contains("2/5"))
        val retry = AsrProgressFormatter.formatCloudLabel(
            null, null, 4, estimatedTotal = false,
            phase = CloudAsrPhase.RETRYING,
            detail = AsrProgressFormatter.retryDetail(429, 4_000, 0, 3, 1),
        )
        assertTrue(retry.contains("429"))
        assertTrue(retry.contains("1/3"))
    }

    @Test fun durationFormattingRespectsHourThreshold() {
        assertEquals("18:20", AsrProgressFormatter.formatDuration(1_100_000))
        assertEquals("01:15:20", AsrProgressFormatter.formatDuration(4_520_000))
    }

    @Test fun outOfOrderCompletionIncreasesMonotonicProcessedDuration() {
        val chunkA = Mp3SliceChunk(1, File("a"), 0.0, 540_000.0, 1)
        val chunkB = Mp3SliceChunk(2, File("b"), 540_000.0, 1_080_000.0, 1)
        var processed = 0L
        processed = AsrProgressFormatter.monotonicProcessed(processed, mapOf(2 to chunkB), null, null)
        assertEquals(540_000, processed)
        processed = AsrProgressFormatter.monotonicProcessed(processed, mapOf(1 to chunkA, 2 to chunkB), null, null)
        assertEquals(1_080_000, processed)
        val percent = AsrProgressFormatter.progressPercent(processed, 3_600_000, estimatedTotal = false)!!
        assertTrue(percent in 29..31)
        assertTrue(percent < 100)
    }

    @Test fun cloudLabelCoversSlicingUploadingRetryingAndCompleted() {
        val slicing = AsrProgressFormatter.formatCloudLabel(
            null, null, null, estimatedTotal = false,
            phase = CloudAsrPhase.SLICING, detail = "音频切片中…",
        )
        assertEquals("音频切片中…", slicing)

        val uploading = AsrProgressFormatter.formatCloudLabel(
            0L, 180_000L, 4, estimatedTotal = false,
            completedChunks = 0, totalChunks = 3, phase = CloudAsrPhase.UPLOADING, detail = "已等待 6s",
        )
        assertTrue(uploading.contains("0/3"))
        assertTrue(uploading.contains("已等待 6s"))

        val retry = AsrProgressFormatter.formatCloudLabel(
            null, null, 4, estimatedTotal = false,
            phase = CloudAsrPhase.RETRYING,
            detail = AsrProgressFormatter.retryDetail(503, 4_000, 0, 3, 1),
        )
        assertTrue(retry.contains("503"))

        val done = AsrProgressFormatter.formatCloudLabel(
            180_000L, 180_000L, 4, estimatedTotal = false,
            completedChunks = 3, totalChunks = 3, phase = CloudAsrPhase.COMPLETED,
        )
        assertTrue(done.contains("完成"))
    }

    @Test fun distillProgressLabelShowsChunkCountsForCloudStage() {
        val progress = DistillProgress(
            stage = DistillStage.TRANSCRIBING_CLOUD,
            processedMs = 920_000,
            totalMs = 2_200_000,
            parallelism = 4,
            completedChunks = 1,
            totalChunks = 3,
            cloudPhase = CloudAsrPhase.UPLOADING,
        )
        assertTrue(AsrProgressFormatter.containsChunkFraction(progress.label))
        assertTrue(progress.label.contains("1/3"))
    }
}