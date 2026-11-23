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

    @Test fun cloudLabelNeverUsesChunkFraction() {
        val label = AsrProgressFormatter.formatCloudLabel(1_520_000, 3_600_000, 4, estimatedTotal = false)
        assertFalse(AsrProgressFormatter.containsChunkFraction(label))
        assertTrue(label.contains("%"))
        assertTrue(label.contains("已处理"))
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

    @Test fun distillProgressLabelAvoidsChunkCounts() {
        val progress = DistillProgress(
            stage = DistillStage.TRANSCRIBING_CLOUD,
            processedMs = 920_000,
            totalMs = 2_200_000,
            parallelism = 4,
        )
        assertFalse(AsrProgressFormatter.containsChunkFraction(progress.label))
    }
}