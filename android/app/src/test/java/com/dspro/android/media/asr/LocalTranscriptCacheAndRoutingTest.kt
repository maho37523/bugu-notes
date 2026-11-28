package com.dspro.android.media.asr

import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.ai.ChaosDistiller
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.DistillCompletion
import com.dspro.android.data.notes.DistillStage
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.domain.media.SoftTranscriptResult
import com.dspro.android.domain.media.TranscriptProvider
import com.dspro.android.media.DistillVisuals
import com.dspro.android.media.ResolvedMedia
import com.dspro.android.media.ResolvedMediaType
import com.dspro.android.media.TranscriptChunker
import com.dspro.android.media.VideoDistiller
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.SocketTimeoutException

class LocalTranscriptCacheAndRoutingTest {
    @get:Rule val files = TemporaryFolder()
    private val config = ApiConfig(apiKey = "fixture", model = "fixture", backgroundAiEnabled = true, deepMediaEnabled = true)
    private val media = NoteEntity("fixture", "音频", "", createdAt = 1, updatedAt = 1, isChaosEntry = true, mediaType = "AUDIO")
    private val draft = DistillCompletion(
        """{"title":"示例音频","s":"具体测试说明。","points":["<|zh|>我正在整理正文。另有三组数据可供复核，均使用相同取样条件。 https://example.test","音频转写中 42%…","原文链接：file:///data/user/0/private.wav"],"todos":[],"send":""}""",
    )

    @Test fun aMainBrainTimeoutCanRetryUsingTheCompletedPersistentCache() = runBlocking {
        val modelDir = files.newFolder("models")
        val model = AsrModelFile("fixture.onnx", emptyList(), 1L)
        modelDir.resolve(model.name).writeText("installed")
        val models = AsrModelManager(modelDir, files = listOf(model), usableBytes = { MIN_MODEL_FREE_BYTES })
        val pcmSource = files.newFile("fixture.wav").apply { writeText("synthetic media fingerprint") }
        val cacheDir = files.newFolder("cache")
        val firstBackend = FixtureBackend(text = "测试语音。通过合成音频验证离线模型识别结果能够跨主脑失败和重试保留。")
        val secondBackend = FixtureBackend()
        var decodes = 0
        val decoder = AudioDecoder { _, emit ->
            decodes++
            emit(FloatArray(16_000) { 0.5f }, 1000, 1000)
            AudioDecodeResult.Decoded(1000)
        }
        val note = media.copy(mediaType = "VIDEO", localMediaUri = null)
        val key = TranscriptFingerprint.local(pcmSource)
        fun provider(backend: FixtureBackend) =
            LocalAsrTranscriptProvider(models, LocalAsrEngine(backend, decoder), LocalTranscriptCache(cacheDir)) { key }

        val stages = mutableListOf<DistillStage>()
        val first = VideoDistiller({ config }, { error("unexpected page") }, localTranscripts = provider(firstBackend),
            prepareVisuals = { _, _, _, _ -> error("ASR should skip visuals") }, complete = { _, _, input, images, _, _ ->
                assertTrue("[00:00] 测试语音。通过合成音频验证离线模型识别结果能够跨主脑失败和重试保留。" in input && images.isEmpty())
                throw SocketTimeoutException()
            })
        val failed = ChaosDistiller({ config }, first).distill(note, localVideoUri = "content://fixture/video",
            onStage = stages::add) { null }
        assertTrue(failed is ChaosDistillResult.Failed)
        assertEquals(listOf(DistillStage.TRANSCRIBING_LOCAL, DistillStage.EXTRACTING_VISUAL_ANCHORS,
            DistillStage.DISTILLING), stages.distinct())
        assertEquals(listOf(16_000), firstBackend.chunks)
        assertEquals(1, firstBackend.releases)
        assertTrue(cacheDir.resolve("$key.json").isFile)

        // Both a fresh provider and the original temporary share URI can be absent on retry.
        modelDir.resolve(model.name).delete()
        val retry = VideoDistiller({ config }, { error("unexpected page") }, localTranscripts = provider(secondBackend),
            prepareVisuals = { _, _, _, _ -> error("cache should skip visuals") }, complete = { _, _, input, images, _, _ ->
                assertTrue("[00:00] 测试语音。通过合成音频验证离线模型识别结果能够跨主脑失败和重试保留。" in input && images.isEmpty())
                draft
            })
        val result = retry.distill(note, null) as ChaosDistillResult.Done
        assertEquals(1, decodes)
        assertTrue(secondBackend.chunks.isEmpty() && secondBackend.threads == 0 && secondBackend.releases == 0)
        val body = result.payload(note, null).content
        assertTrue("我正在整理正文。" in body)
        for (removed in listOf("<|", "https://", "file://", "42%", "/data/user/")) assertFalse(body.contains(removed))
        assertEquals(LocalTranscriptResult.Ready("[00:00] 测试语音。通过合成音频验证离线模型识别结果能够跨主脑失败和重试保留。"),
            provider(secondBackend).fetch("content://fixture/same-video", null) { error("no ASR progress on a cache hit") })
    }

    @Test fun officialSubtitlesAlwaysWinAndUseNoVisuals() = runBlocking {
        val video = VideoDistiller({ config }, { error("unexpected page") },
            transcripts = TranscriptProvider { SoftTranscriptResult(transcript = "[00:00] YouTube 官网软字幕".repeat(12)) },
            resolve = { ResolvedMedia(ResolvedMediaType.VIDEO, softSubtitle = "[00:00] B 站官网软字幕正文".repeat(12)) },
            localTranscripts = LocalMediaTranscriptProvider { _, _, _ -> error("soft captions have priority") },
            prepareVisuals = { _, _, _, _ -> error("fallback was unused") },
            complete = { _, _, input, images, _, _ ->
                assertTrue("官网软字幕" in input && images.isEmpty())
                draft
            })
        for (url in listOf("https://www.bilibili.com/video/BV01", "https://www.youtube.com/watch?v=fixture")) {
            assertTrue(video.distill(media.copy(mediaType = "LINK"), url) is ChaosDistillResult.Done)
        }
    }

    @Test fun videoFallbacksAndAudioMissingModelAreTypedBeforeAnyMainBrainRequest() = runBlocking {
        val modelDir = files.newFolder("models")
        val fakeModel = AsrModelFile("fixture.onnx", emptyList(), 1L)
        val models = AsrModelManager(modelDir, files = listOf(fakeModel), usableBytes = { MIN_MODEL_FREE_BYTES })
        val backend = FixtureBackend()
        val engine = LocalAsrEngine(backend, AudioDecoder { _, _ -> AudioDecodeResult.NoAudioTrack })
        val provider = LocalAsrTranscriptProvider(models, engine, LocalTranscriptCache(files.newFolder("cache"))) { null }
        val audio = media.copy(localMediaUri = "content://fixture/audio")
        val video = media.copy(mediaType = "VIDEO", localMediaUri = "content://fixture/video")
        var frames = 0
        val distiller = VideoDistiller({ config }, { error("unexpected page") }, localTranscripts = provider,
            prepareVisuals = { _, _, _, _ -> DistillVisuals(panoramas = listOf(files.newFile("visual-${frames++}.jpg"))) },
            encodeImage = { file, _ -> file.name },
            complete = { _, _, _, images, _, _ -> assertTrue(images.single().startsWith("visual-")); draft })

        assertEquals(LocalTranscriptResult.ModelNotInstalled, provider.fetch(audio.localMediaUri, null) {})
        assertEquals(ChaosDistillResult.Failed(MODEL_REQUIRED_MESSAGE), distiller.distill(audio, null))
        assertTrue(distiller.distill(video, null) is ChaosDistillResult.Done)
        modelDir.resolve(fakeModel.name).writeText("x")
        assertEquals(LocalTranscriptResult.NoAudioTrack, provider.fetch(video.localMediaUri, null) {})
        assertTrue(distiller.distill(video, null) is ChaosDistillResult.Done)
        assertEquals(2, frames)
        assertEquals(0, backend.threads)
    }

    @Test fun audioUsesMapReduceWithoutImagesAndPreservesTheEndOfLongTranscripts() = runBlocking {
        val transcript = "甲".repeat(73_000) + "最后一节原话。"
        val chunks = TranscriptChunker.split(transcript, local = true)
        assertTrue(chunks.size > TranscriptChunker.MAX_CHUNKS)
        assertTrue(chunks.all { it.length <= 6_000 } && chunks.last().contains("最后一节原话。"))
        val requests = java.util.concurrent.ConcurrentLinkedQueue<String>()
        val distiller = VideoDistiller({ config }, { error("unexpected page") },
            localTranscripts = LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready(transcript) },
            prepareVisuals = { _, _, _, _ -> error("audio has no visual route") },
            complete = { _, system, input, images, _, _ ->
                assertTrue(images.isEmpty())
                requests.add(input)
                if ("结构化笔记" in system) draft else DistillCompletion("合成语音中的要点。")
            })
        assertTrue(distiller.distill(media.copy(localMediaUri = "content://fixture/audio"), null) is ChaosDistillResult.Done)
        assertTrue(requests.any { "最后一节原话。" in it })
        assertEquals(chunks.size, requests.count { "<转写稿>" in it })
    }

    @Test fun fingerprintDetectsChangedTailAndNormalizesRemoteUrls() {
        val file = files.newFile("sound")
        file.writeBytes(ByteArray(140_000))
        val first = TranscriptFingerprint.local(file)
        val modified = file.lastModified()
        java.io.RandomAccessFile(file, "rw").use { it.seek(it.length() - 1); it.write(1) }
        file.setLastModified(modified)
        assertNotEquals(first, TranscriptFingerprint.local(file))
        assertEquals(TranscriptFingerprint.remote("HTTPS://EXAMPLE.test:443/a/../b#chapter"),
            TranscriptFingerprint.remote("https://example.test/b"))
    }
}
