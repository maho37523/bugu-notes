package com.dspro.android.distill

import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.ai.ChaosDistiller
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.DistillCompletion
import com.dspro.android.data.notes.*
import com.dspro.android.media.ResolvedMedia
import com.dspro.android.media.ResolvedMediaType
import com.dspro.android.media.VideoDistiller
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class DistillStageStateTest {
    private val url = "https://example.invalid/notes.html"
    private val config = ApiConfig(apiKey = "fixture", model = "deepseek-flash", backgroundAiEnabled = true)

    @Test fun captureStartsInParsingAndMovesThroughExtractionAndDistilling() = runBlocking {
        val row = chaosCapture("capture", url, "LINK", null)
        val visited = mutableListOf(row.chaosCard().stage)
        assertEquals("", row.content)
        assertEquals(url, row.sourceUrl)
        val video = VideoDistiller({ config }, { "网页正文" }, complete = { _, _, _, _, _, _ ->
            DistillCompletion("""{"title":"合成标题","s":"完整导语。","points":["论点"],"todos":[],"send":"摘要"}""", false)
        })
        val result = ChaosDistiller({ config }, video).distill(row, onStage = { visited += it }) { null }
        assertTrue(result is ChaosDistillResult.Done)
        visited += DistillStage.fromStatus("DONE")
        assertEquals(listOf(DistillStage.PARSING_LINK, DistillStage.EXTRACTING_MEDIA, DistillStage.DISTILLING,
            DistillStage.DONE), visited)
    }

    @Test fun riskControlAndFailureAreDistinctTerminalStates() = runBlocking {
        val guarded = chaosCapture("guarded", "https://www.xiaohongshu.com/explore/fixture", "LINK", null)
        val resolver = VideoDistiller({ config }, { error("风控条目不能降级成网页摘要") },
            resolve = { ResolvedMedia(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT) })
        val result = ChaosDistiller({ config }, resolver).distill(guarded) { null }
        assertTrue(result is ChaosDistillResult.NeedsForegroundExtract)
        assertEquals(DistillStage.NEEDS_WEB_EXTRACT, DistillStage.fromStatus(NEEDS_FOREGROUND_EXTRACT))
        val failed = ChaosDistiller({ config }, VideoDistiller({ config }, { error("网页不可用") }))
            .distill(chaosCapture("fail", url, "LINK", null)) { null }
        assertEquals(ChaosDistillResult.Failed("网页不可用"), failed)
        assertEquals(DistillStage.FAILED, guarded.copy(distillStatus = "FAILED", distillError = "网页不可用").chaosCard().stage)
    }

    @Test fun cancelJoinsWorkBeforeResettingAndRetainsSourceForRetry() = runBlocking {
        var row = chaosCapture("cancelled", url, "LINK", null)
        val started = CompletableDeferred<Unit>()
        val exited = CompletableDeferred<Unit>()
        val work = NoteDistillTasks()
        val job = launch {
            assertFalse(work.run(row.id) {
                started.complete(Unit)
                try { awaitCancellation() } finally { exited.complete(Unit) }
            })
        }
        withTimeout(1_000) {
            started.await()
            work.stop(row.id) {
                assertTrue(exited.isCompleted)
                row = row.copy(distillStatus = "NONE")
            }
            job.join()
        }
        assertEquals(DistillStage.IDLE, row.chaosCard().stage)
        assertEquals(url, row.sourceUrl)
        assertEquals(DistillStage.PARSING_LINK, row.copy(distillStatus = "PENDING").chaosCard().stage)
    }
}
