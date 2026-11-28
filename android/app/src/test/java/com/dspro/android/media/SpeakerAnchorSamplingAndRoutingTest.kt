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
import com.dspro.android.media.asr.LocalTranscriptCache
import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.media.asr.TranscriptFingerprint
import com.dspro.android.media.asr.UnifiedTranscriptRouter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

class SpeakerAnchorSamplingAndRoutingTest {
    @get:Rule val files = TemporaryFolder()
    private val config = ApiConfig(apiKey = "fixture", model = "main", fastModel = "fast",
        backgroundAiEnabled = true, deepMediaEnabled = true)
    private val local = NoteEntity("test", "合成视频", "", createdAt = 1, updatedAt = 1,
        mediaType = "VIDEO", localMediaUri = "content://test/video", isChaosEntry = true)
    private val text = "[00:01][说话人1] 主持人介绍视频的开场背景，嘉宾随后详细说明论证过程并给出了清楚具体的对照案例。"
    private val draft = DistillCompletion("""{"title":"合成笔记","s":"节目整理。","points":["[00:01][Speaker 0]<|zh|>观点。嘉宾对照五组样本解释结果和限制。 提取来源 https://example.org"],"todos":[],"send":"节目整理。"}""")

    @Test fun samplesShortAndLongMediaInBoundsWithDenseOpening() {
        assertEquals(4, SpeakerAnchorSampling.times(30_000).size)
        for (duration in listOf(30_000L, 300_000L, 5_400_000L)) {
            val times = SpeakerAnchorSampling.times(duration)
            assertEquals(times.sorted().distinct(), times)
            assertTrue(times.all { it in 1000..duration - 1000 })
            if (duration >= 60_000) {
                assertEquals(8, times.size)
                assertTrue(times.take(3).all { it <= minOf(duration / 5, 180_000) })
                assertTrue(times[3] - times[2] > times[2] - times[1])
            }
        }
    }

    @Test fun sparseSoftSubtitleFallsBackToAsrInsteadOfMetadataDistill() = runBlocking {
        var transcribed = false
        val distiller = VideoDistiller({ config }, { error("unexpected page text") },
            resolve = {
                ResolvedMedia(
                    ResolvedMediaType.VIDEO,
                    title = "B站标题",
                    pageText = "仅有简介不应充当字幕",
                    softSubtitle = "开篇一句",
                    durationSeconds = 1_800,
                    video = MediaSource("https://example.org/video.mp4"),
                )
            },
            downloadTrack = { _, _, _, _ -> files.newFile("bili.mp4") },
            localTranscripts = LocalMediaTranscriptProvider { _, _, _ ->
                transcribed = true
                LocalTranscriptResult.Ready(text)
            },
            prepareVisuals = { _, _, _, _ -> error("unexpected visual fallback") },
            complete = { _, _, input, _, _, _ ->
                assertTrue(transcribed)
                assertTrue(text in input)
                draft
            })
        assertTrue(distiller.distill(local.copy(mediaType = "LINK"), "https://www.bilibili.com/video/BV123") is ChaosDistillResult.Done)
    }

    @Test fun officialSubtitlesSkipDownloadsAndAsrEvenIfMediaIsResolvable() = runBlocking {
        val distiller = VideoDistiller({ config }, { error("unexpected page text") },
            resolve = { ResolvedMedia(ResolvedMediaType.VIDEO, softSubtitle = text, video = MediaSource("https://example.org/video.mp4")) },
            downloadTrack = { _, _, _, _ -> error("unexpected download") },
            localTranscripts = LocalMediaTranscriptProvider { _, _, _ -> error("unexpected ASR") },
            anchors = { _, _, _ -> error("no local video") },
            prepareVisuals = { _, _, _, _ -> error("unexpected visual fallback") },
            complete = { target, _, input, images, _, _ ->
                assertEquals("main", target.model)
                assertTrue("[00:01]" in input && images.isEmpty())
                draft
            })
        assertTrue(distiller.distill(local.copy(mediaType = "LINK"), "https://www.bilibili.com/video/BV123") is ChaosDistillResult.Done)
    }

    @Test fun localVideoUsesAnchorsAndCleansThemWithoutUsingCoverOrVisualFallback() = runBlocking {
        val image = files.newFile("temporary-stamped.jpg")
        val distiller = VideoDistiller({ config }, { error("unexpected page text") },
            localTranscripts = LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready(text) },
            anchors = { source, hourly, _ -> assertEquals(local.localMediaUri, source); assertFalse(hourly); listOf(image) },
            prepareVisuals = { _, _, _, _ -> error("ROI walls are only a fallback") },
            encodeImage = { file, _ -> file.name },
            complete = { target, _, input, images, _, _ ->
                assertEquals("", target.fastModel)
                assertTrue(text in input)
                assertEquals(listOf(image.name), images)
                draft
            })
        val result = distiller.distill(local, null) as ChaosDistillResult.Done
        assertFalse(image.exists())
        val payload = result.payload(local, null)
        assertNull(payload.coverImagePath)
        for (marker in listOf("00:01", "Speaker 0", "<|zh|>", "提取来源", "https://")) {
            assertFalse(marker, marker in payload.content)
        }
    }

    @Test fun onlyNoAudioTrackUsesVisualFallbackForLocalImports() = runBlocking {
        val panorama = files.newFile()
        val distiller = VideoDistiller({ config }, { error("unexpected page text") },
            localTranscripts = LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.NoAudioTrack },
            anchors = { _, _, _ -> error("silence has no speech anchors") },
            prepareVisuals = { _, _, _, _ -> DistillVisuals(panoramas = listOf(panorama)) },
            encodeImage = { file, _ -> file.name },
            complete = { _, _, _, images, _, _ -> assertEquals(listOf(panorama.name), images); draft })
        assertTrue(distiller.distill(local, null) is ChaosDistillResult.Done)
        assertFalse(panorama.exists())
        val blocked = VideoDistiller({ config }, { error("unexpected page text") },
            localTranscripts = LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Empty },
            prepareVisuals = { _, _, _, _ -> error("must not slice") },
            complete = { _, _, _, _, _, _ -> draft })
        assertTrue(blocked.distill(local, null) is ChaosDistillResult.Failed)
    }

    @Test fun cloudFailureUsesLocalOnlyWhenEnabledAndCacheSkipsBothEngines() = runBlocking {
        val cache = LocalTranscriptCache(files.newFolder("cache"))
        val key = TranscriptFingerprint.remote("https://example.org/source.m4a")
        var enabled = false
        var uploads = 0
        var localRuns = 0
        val stages = mutableListOf<DistillProgress>()
        val router = UnifiedTranscriptRouter(
            local = LocalMediaTranscriptProvider { _, _, progress ->
                localRuns++
                progress(.42f)
                LocalTranscriptResult.Ready(text)
            },
            cache = cache, fingerprint = { key },
            loadConfig = { CloudAsrConfig(useCloud = true, fallback = enabled) },
            cloud = { _, _, _, _ -> uploads++; LocalTranscriptResult.Error("API Key 无效") },
        )
        val source = requireNotNull(local.localMediaUri)
        assertEquals(LocalTranscriptResult.Error("API Key 无效"), router.transcribe(source, progress = stages::add))
        assertEquals(0, localRuns)
        enabled = true
        assertEquals(LocalTranscriptResult.Ready(text), router.transcribe(source, progress = stages::add))
        assertTrue(stages.any { it.stage == DistillStage.TRANSCRIBING_LOCAL && it.fallback })
        assertEquals(LocalTranscriptResult.Ready(text), router.transcribe(source) { error("unexpected progress on cached retry") })
        assertEquals(2, uploads)
        assertEquals(1, localRuns)
    }

    @Test fun longTranscriptSendsAnchorsOnceAndReusesOnlyTextRoster() = runBlocking {
        val frame = files.newFile("one-sheet.jpg")
        val calls = ConcurrentLinkedQueue<Pair<String, List<String>>>()
        val distiller = VideoDistiller({ config }, { error("unexpected page text") },
            localTranscripts = LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready(text.repeat(230)) },
            anchors = { _, _, _ -> listOf(frame) },
            prepareVisuals = { _, _, _, _ -> error("unexpected video walls") },
            encodeImage = { file, _ -> file.name },
            complete = { _, system, input, images, _, _ ->
                calls.add(input to images)
                when {
                    "300 字内纯文本" in system -> DistillCompletion("主持人介绍背景。")
                    "结构化笔记" in system -> draft
                    else -> DistillCompletion("论证过程和对照案例。")
                }
            })
        assertTrue(distiller.distill(local, null) is ChaosDistillResult.Done)
        assertEquals(1, calls.count { it.second.isNotEmpty() })
        assertTrue(calls.filter { it.second.isEmpty() }.all { "<说话人名单>\n主持人介绍背景。" in it.first })
        assertFalse(frame.exists())
    }

    @Test fun downloadedPodcastIsRemovedBeforeMainRequestAndRetryNeverDownloadsAgain() = runBlocking {
        val cache = LocalTranscriptCache(files.newFolder("retry-cache"))
        val episode = PodcastLink.Audio(java.net.URI("https://example.org/fixture.mp3"), "合成节目")
        var downloads = 0
        var uploads = 0
        var attempts = 0
        var file: File? = null
        val router = UnifiedTranscriptRouter(LocalMediaTranscriptProvider { _, _, _ -> error("unexpected offline run") },
            cache = cache, loadConfig = { CloudAsrConfig(useCloud = true) },
            cloud = { _, _, _, _ -> uploads++; LocalTranscriptResult.Ready(text) })
        val distiller = VideoDistiller({ config }, { error("unexpected page text") },
            transcriptRouter = router,
            resolvePodcast = { _, _ -> episode },
            downloadPodcast = { _, notify -> downloads++; notify(45); files.newFile().also { file = it } },
            complete = { _, _, _, images, _, _ ->
                assertFalse(file!!.exists())
                assertTrue(images.isEmpty())
                if (++attempts == 1) throw java.net.SocketTimeoutException()
                draft
            })
        val note = local.copy(mediaType = "LINK")
        assertTrue(runCatching { distiller.distill(note, "https://example.org/fixture.mp3") }.isFailure)
        assertTrue(distiller.distill(note, "https://example.org/fixture.mp3") is ChaosDistillResult.Done)
        assertEquals(1, uploads)
        assertEquals(1, downloads)
    }
}
