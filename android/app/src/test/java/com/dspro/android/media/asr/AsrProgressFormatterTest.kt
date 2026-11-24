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

    @Test fun cloudLabelShowsProgressWithoutParallelismOrTripleStack() {
        val early = AsrProgressFormatter.formatCloudLabel(
            0L, 3_600_000L, 4, estimatedTotal = false,
            completedChunks = 0, totalChunks = 24, phase = CloudAsrPhase.UPLOADING,
            detail = "已等待 55s",
        )
        assertFalse(early.contains("路并行"))
        assertFalse(early.contains("0%"))
        assertFalse(early.contains("00:00"))
        assertEquals("云端转写 0/24 · 已等待 55s", early)

        val active = AsrProgressFormatter.formatCloudLabel(
            1_520_000, 3_600_000, 4, estimatedTotal = false,
            completedChunks = 2, totalChunks = 5, phase = CloudAsrPhase.UPLOADING,
        )
        assertFalse(active.contains("路并行"))
        assertTrue(active.contains("42%"))
        assertTrue(active.contains("25:20/01:00:00"))

        val timeout = AsrProgressFormatter.formatCloudLabel(
            null, null, 4, estimatedTotal = false,
            phase = CloudAsrPhase.RETRYING,
            detail = AsrProgressFormatter.timeoutRetryDetail(2_000),
        )
        assertEquals("请求超时，2s 后重试", timeout)
    }

    @Test fun durationFormattingRespectsHourThreshold() {
        assertEquals("18:20", AsrProgressFormatter.formatDuration(1_100_000))
        assertEquals("01:15:20", AsrProgressFormatter.formatDuration(4_520_000))
    }

    @Test fun outOfOrderCompletionIncreasesMonotonicProcessedDuration() {
        val chunkA = Mp3SliceChunk(1, File("a"), 0.0, 90_000.0, 1)
        val chunkB = Mp3SliceChunk(2, File("b"), 90_000.0, 180_000.0, 1)
        var processed = 0L
        processed = AsrProgressFormatter.monotonicProcessed(processed, mapOf(2 to chunkB), null, null)
        assertEquals(90_000, processed)
        processed = AsrProgressFormatter.monotonicProcessed(processed, mapOf(1 to chunkA, 2 to chunkB), null, null)
        assertEquals(180_000, processed)
        val percent = AsrProgressFormatter.progressPercent(processed, 3_600_000, estimatedTotal = false)!!
        assertTrue(percent in 4..6)
        assertTrue(percent < 100)
    }

    @Test fun cloudLabelCoversSlicingUploadingRetryingAndCompleted() {
        val slicing = AsrProgressFormatter.formatCloudLabel(
            null, null, null, estimatedTotal = false,
            phase = CloudAsrPhase.SLICING, detail = "音频切片中…",
        )
        assertEquals("音频切片中…", slicing)

        val uploading = AsrProgressFormatter.formatCloudLabel(
            90_000L, 180_000L, 4, estimatedTotal = false,
            completedChunks = 1, totalChunks = 3, phase = CloudAsrPhase.UPLOADING,
            detail = "已等待 6s",
        )
        assertEquals("云端转写 50% · 已等待 6s", uploading)

        val retry = AsrProgressFormatter.formatCloudLabel(
            null, null, 4, estimatedTotal = false,
            phase = CloudAsrPhase.RETRYING,
            detail = AsrProgressFormatter.retryDetail(503, 4_000, 0, 3, 1),
        )
        assertTrue(retry.contains("503"))
        assertEquals("服务暂不可用 (500)，2s 后重试（1/1 段）", AsrProgressFormatter.retryDetail(500, 2_000, 0, 1, 1))

        val done = AsrProgressFormatter.formatCloudLabel(
            180_000L, 180_000L, 4, estimatedTotal = false,
            completedChunks = 3, totalChunks = 3, phase = CloudAsrPhase.COMPLETED,
        )
        assertEquals("云端转写完成", done)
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
        assertTrue(progress.label.contains('%'))
        assertTrue(progress.label.contains("/"))
        assertFalse(progress.label.contains("路并行"))
    }
}