package com.dspro.android.media

import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.DistillCompletion
import com.dspro.android.data.notes.DistillProgress
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.domain.media.MediaSource
import com.dspro.android.media.asr.CloudAsrConfig
import com.dspro.android.media.asr.LocalMediaTranscriptProvider
import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.media.asr.UnifiedTranscriptRouter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class SpeechFirstVideoPolicyTest {
    @get:Rule val files = TemporaryFolder()
    private val config = ApiConfig(apiKey = "fixture", model = "main", backgroundAiEnabled = true, deepMediaEnabled = true)
    private val page = "https://www.douyin.com/video/fixture"
    private val note = NoteEntity("fixture", "待整理", page, createdAt = 1, updatedAt = 1, isChaosEntry = true, mediaType = "LINK")
    private val draft = DistillCompletion(
        """{"title":"📹 测试笔记","content":"口播整理回归：转写稿必须先于画面进入主脑，这条正文仅用于单测成稿门禁。","points":["提取来源：转写稿"],"todos":[],"send":""}""",
    )

    @Test fun policyBlocksVisualPrimaryOnSparseSpeech() {
        assertNotNull(
            SpeechFirstVideoPolicy.blocksVisualBypass(
                com.dspro.android.network.SocialPlatform.DOUYIN,
                ResolvedMedia(ResolvedMediaType.VIDEO, video = MediaSource("https://v.douyinvod.com/a.mp4")),
                LocalTranscriptResult.Ready("嗯"),
            ),
        )
        assertNull(
            SpeechFirstVideoPolicy.blocksVisualBypass(
                com.dspro.android.network.SocialPlatform.DOUYIN,
                ResolvedMedia(ResolvedMediaType.VIDEO, video = MediaSource("https://v.douyinvod.com/a.mp4")),
                LocalTranscriptResult.NoAudioTrack,
            ),
        )
    }

    @Test fun douyinSparseTranscriptNeverCallsMainBrain() = runBlocking {
        var visuals = 0
        var calls = 0
        val stages = mutableListOf<DistillStage>()
        val progress = mutableListOf<DistillStage>()
        val distiller = VideoDistiller(
            { config },
            { error("no page") },
            resolve = {
                ResolvedMedia(ResolvedMediaType.VIDEO, "标题", "简介", video = MediaSource("https://v.douyinvod.com/v.mp4"))
            },
            downloadTrack = { _, _, _, _ -> files.newFile("clip.mp4") },
            transcriptRouter = UnifiedTranscriptRouter(
                LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready("嗯嗯") },
                loadConfig = { CloudAsrConfig(useCloud = false) },
            ),
            prepareVisuals = { _, _, _, _ -> visuals++; DistillVisuals(panoramas = listOf(files.newFile("f.jpg"))) },
            complete = { _, _, _, _, _, _ -> calls++; draft },
        )
        val result = distiller.distill(note, page, onStage = { stages += it }, onProgress = { progress += it.stage })
        assertTrue(result is ChaosDistillResult.Failed)
        assertTrue((result as ChaosDistillResult.Failed).error.contains("转写稿不足"))
        assertEquals(0, visuals)
        assertEquals(0, calls)
        assertTrue(progress.any { it == DistillStage.DOWNLOADING_AUDIO })
        assertTrue(progress.any { it in setOf(DistillStage.TRANSCRIBING_CLOUD, DistillStage.TRANSCRIBING_LOCAL) })
        assertFalse(stages.contains(DistillStage.DISTILLING))
    }

    @Test fun douyinSubstantialTranscriptUsesTranscriptPrompt() = runBlocking {
        val text = "口播".repeat(90)
        var distills = 0
        val distiller = VideoDistiller(
            { config },
            { error("no page") },
            resolve = {
                ResolvedMedia(ResolvedMediaType.VIDEO, video = MediaSource("https://v.douyinvod.com/v.mp4"))
            },
            downloadTrack = { _, _, _, _ -> files.newFile("clip.mp4") },
            transcriptRouter = UnifiedTranscriptRouter(
                LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready(text) },
                loadConfig = { CloudAsrConfig(useCloud = false) },
            ),
            prepareVisuals = { _, _, _, _ -> error("must not slice before transcript distillation") },
            complete = { _, system, input, _, _, _ ->
                distills++
                assertTrue("转录稿是第一事实源" in system)
                assertTrue("<转写稿>" in input && text.take(20) in input)
                draft
            },
        )
        assertTrue(distiller.distill(note, page) is ChaosDistillResult.Done)
        assertEquals(1, distills)
    }

    @Test fun xhsEmptyAsrDoesNotEnterVisualDistill() = runBlocking {
        val xhs = "https://www.xiaohongshu.com/explore/fixture"
        val distiller = VideoDistiller(
            { config },
            { error("no page") },
            resolve = {
                ResolvedMedia(ResolvedMediaType.VIDEO, video = MediaSource("https://sns-video.xhscdn.com/v.mp4"))
            },
            downloadTrack = { _, _, _, _ -> files.newFile("clip.mp4") },
            transcriptRouter = UnifiedTranscriptRouter(
                LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Empty },
                loadConfig = { CloudAsrConfig(useCloud = false) },
            ),
            prepareVisuals = { _, _, _, _ -> error("empty transcript must not open visual distill") },
            complete = { _, _, _, _, _, _ -> draft },
        )
        val result = distiller.distill(note.copy(content = xhs), xhs)
        assertTrue(result is ChaosDistillResult.Failed)
        assertTrue((result as ChaosDistillResult.Failed).error.contains("不能替代音频转写"))
    }
}