package com.dspro.android.media

import com.dspro.android.ai.ChaosDerived
import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.ai.ChaosDistiller
import com.dspro.android.ai.REQUEST_FRAMING_TOKENS
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.DeepSeekClient
import com.dspro.android.data.DistillCompletion
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.domain.media.MediaSource
import com.dspro.android.media.asr.LocalMediaTranscriptProvider
import com.dspro.android.media.asr.LocalTranscriptResult
import com.dspro.android.media.asr.UnifiedTranscriptRouter
import com.dspro.android.distill.NoteDistillTasks
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class VideoDistillerTest {
    @get:Rule val files = TemporaryFolder()

    private val config = ApiConfig(apiKey = "fixture", model = "deepseek-flash", fastModel = "fast-fixture",
        backgroundAiEnabled = true, deepMediaEnabled = true)
    private val url = "https://b23.tv/synthetic"
    private val note = NoteEntity("fixture", "待提纯", "读书笔记 $url", createdAt = 1, updatedAt = 1,
        isChaosEntry = true, mediaType = "LINK")
    private val draft =
        """{"title":"📹 读书笔记 【L2 双轨视觉】 提取来源为字幕","s":"🎧 作者张三提到 42 个案例 https://example.org/from","points":["提取来源：软字幕 https://example.org","未检测到可读字幕，所以降级","【硬字幕 ROI】《示例书》作者张三","延伸条目 [作者简介](https://example.org/bio)"],"todos":["技术状态：抓流失败","核对 42 个案例"],"send":"📹 核对书目\n提取来源：https://example.org"}"""

    @Test fun localVideoMapsFullBodyAndKeepsOnlyItsSingleFrame() = runBlocking {
        val wall = files.newFile("subtitle_wall.jpg")
        val grid = files.newFile("grid.jpg")
        val temporaryCover = files.newFile("distill-cover-fixture.jpg")
        val savedCover = files.newFile("cover_fixture.jpg")
        val localNote = note.copy(mediaType = "VIDEO", title = "视频", content = "")
        val distiller = VideoDistiller({ config }, { error("unexpected page request") },
            prepareVisuals = { _, _, _, _ -> DistillVisuals(listOf(wall), listOf(grid), coverFrame = temporaryCover) },
            encodeImage = { image, _ -> image.name },
            complete = { _, _, _, images, _, _ ->
                assertEquals(listOf(wall.name, grid.name), images)
                DistillCompletion("""{"title":"原始标题","s":"完整导语。未完成部分","points":["正文第一条","正文第二条"],"todos":[],"send":""}""")
            })
        val result = distiller.distill(localNote, null, localVideoUri = "content://fixture/video") as ChaosDistillResult.Done
        val payload = result.payload(localNote, savedCover.path)
        assertEquals("完整导语。", payload.summary)
        assertTrue(payload.content.contains("正文第一条") && payload.content.contains("正文第二条"))
        assertEquals(savedCover.path, payload.coverImagePath)
        assertNull(result.payload(localNote, grid.path).coverImagePath)
        assertFalse(wall.exists() || grid.exists() || temporaryCover.exists())
        assertTrue(savedCover.exists())
    }

    @Test fun deletionWaitsForCancelledWorkAndKeepsTheNextNoteRunnable() = runBlocking {
        val tasks = NoteDistillTasks()
        val started = CompletableDeferred<Unit>()
        val stopped = CompletableDeferred<Unit>()
        val rows = mutableSetOf("video", "next")
        val worker = launch {
            val finished = tasks.run("video") {
                try {
                    started.complete(Unit)
                    awaitCancellation()
                } finally {
                    stopped.complete(Unit)
                }
            }
            assertFalse(finished)
            assertTrue(tasks.run("next") { assertTrue("next" in rows) })
        }
        started.await()
        tasks.stop("video") {
            assertTrue(stopped.isCompleted)
            assertFalse(tasks.run("video") { error("deleted note restarted") })
            rows.remove("video")
        }
        worker.join()
        assertFalse("video" in rows)
    }

    @Test fun l1SkipsWebViewAndSlicingAndCleansTheEntireDraft() = runBlocking {
        val distiller = VideoDistiller({ config }, { error("unexpected page request") },
            resolve = {
                ResolvedMedia(
                    ResolvedMediaType.VIDEO, "书单", "页面原文",
                    softSubtitle = "《示例书》作者张三在分享中详细说明了 42 个案例及其对照证据，并逐条核对了参考书目与数据来源。",
                )
            },
            prepareVisuals = { _, _, _, _ -> error("unexpected slice") },
            complete = { target, prompt, input, images, maxTokens, _ ->
                assertEquals(4096, maxTokens)
                assertEquals(config.model, target.model)
                assertEquals("", target.fastModel)
                assertTrue("转录稿是第一事实源" in prompt && "禁止编造姓名" in prompt)
                assertTrue("页面原文" in input && "42 个案例" in input && url !in input)
                assertTrue(images.isEmpty())
                DistillCompletion(draft)
            })
        val result = ChaosDistiller({ config }, distiller).distill(note) { error("不是本地图片") } as ChaosDistillResult.Done
        val derived = result.derived
        assertEquals("读书笔记", derived.title)
        assertEquals(listOf("《示例书》作者张三", "延伸条目 作者简介"), derived.points)
        assertEquals(listOf("核对 42 个案例"), derived.todos)
        assertEquals("核对书目", derived.send)
        val body = derived.toMarkdown()
        for (marker in listOf("提取来源", "技术状态", "📹", "🎧", "https://", "字幕", "降级", "L2", "ROI")) {
            assertFalse(marker, marker in body || marker in derived.title.orEmpty())
        }
        assertEquals(url, ChaosDerived.sourceUrl(derived.encode()))
        assertEquals(url, ChaosDerived.cached(derived.encode())?.sourceUrl)
    }

    @Test fun l2SendsBothTracksInOrderAndCleansTransientFiles() = runBlocking {
        val wall = files.newFile("wall.jpg")
        val scene = files.newFile("anchor.jpg")
        val request = MediaSource("https://fixture.bilivideo.com/fixture.mp4",
            mapOf("Referer" to "https://www.bilibili.com/"))
        val distiller = VideoDistiller({ config }, { error("unexpected page request") },
            resolve = { ResolvedMedia(ResolvedMediaType.VIDEO, "标题", "页面原文", video = request) },
            prepareVisuals = { _, media, _, _ ->
                assertEquals(request, media.video)
                DistillVisuals(listOf(wall), listOf(scene))
            },
            encodeImage = { file, edge -> assertNull(edge); file.name },
            complete = { target, prompt, input, images, _, low ->
                assertEquals("deepseek-flash", target.model)
                assertEquals(ENTITY_PROMPT, prompt)
                assertTrue("先左后右" in prompt && "没有任何可读字幕" in prompt)
                assertTrue("页面原文" in input && "1 张字幕带图" in input)
                assertEquals(listOf("wall.jpg", "anchor.jpg"), images)
                assertFalse(low)
                DistillCompletion(draft)
            })
        distiller.distill(note, url)
        assertFalse(wall.exists() || scene.exists())
    }

    @Test fun allVideoFailuresGateAiAndKeepTheFailureStage() = runBlocking {
        val cover = files.newFile("cover.jpg")
        val requests = mutableListOf<String>()
        val scenarios = listOf(
            url to ResolvedMedia(ResolvedMediaType.VIDEO, "标题", "页面介绍和点赞",
                failure = MediaResolveFailure(MediaResolveError.PLAYURL, "B站未命中字幕且360p拉流失败(code=HTTP 403)")),
            "https://www.xiaohongshu.com/explore/fixture" to ResolvedMedia(ResolvedMediaType.VIDEO, "标题", "页面介绍和标签",
                failure = MediaResolveFailure(MediaResolveError.VIDEO_URL, "小红书未解析到视频直链（h264）")),
            "https://www.douyin.com/video/42" to ResolvedMedia(ResolvedMediaType.VIDEO, "标题", "页面介绍和标签",
                video = MediaSource("https://v.douyinvod.com/fixture.mp4")),
        )
        for ((address, source) in scenarios) {
            val entry = note.copy(content = address, distilledCollagePath = cover.absolutePath)
            val video = VideoDistiller({ config }, { error("unexpected page fallback") },
                resolve = { source },
                prepareVisuals = { _, _, _, _ -> DistillVisuals(error = "MP4 无法解码") },
                encodeImage = { _, _ -> error("封面预览不能用于推理") },
                complete = { target, _, _, _, _, _ -> requests.add(target.model); DistillCompletion(draft) })
            val result = ChaosDistiller({ config }, video).distill(entry) { null } as ChaosDistillResult.Failed
            val expected = source.failure?.message ?: "抖音：未完成音频转写，不能仅凭画面或简介整理"
            assertEquals(expected, result.error)
        }
        val local = note.copy(mediaType = "VIDEO", content = "合成视频文案 $url")
        val video = VideoDistiller({ config }, { error("unexpected page request") },
            resolve = { error("本地文件不可访问网页") },
            complete = { target, _, _, _, _, _ -> requests.add(target.model); DistillCompletion(draft) })
        assertEquals(ChaosDistillResult.Failed("本地视频：未抽出有效视频帧"), video.distill(local, url))
        assertEquals(0, requests.size)
        assertTrue(cover.exists())
    }

    @Test fun mainModelHandlesAllCaptureRoutesWithZeroFastCalls() = runBlocking {
        val sent = mutableListOf<String>()
        val socialImage = "https://www.xiaohongshu.com/explore/fixture"
        val ordinaryLink = "https://example.org/fixture"
        val video = VideoDistiller({ config }, { "网页原文" },
            resolve = { address ->
                if (address == socialImage) ResolvedMedia(ResolvedMediaType.IMAGE_POST, pageText = "图文正文")
                else ResolvedMedia(ResolvedMediaType.VIDEO, softSubtitle = "作者：张三")
            },
            prepareVisuals = { _, source, _, _ ->
                if (source.mediaType == ResolvedMediaType.IMAGE_POST) DistillVisuals(imageCollage = files.newFile("post.jpg"))
                else DistillVisuals(listOf(files.newFile("local-wall.jpg")), listOf(files.newFile("local-scene.jpg")))
            }, encodeImage = { file, _ -> file.name },
            complete = { target, prompt, input, images, _, _ ->
                assertEquals("", target.fastModel)
                sent += target.model
                when {
                    "图文正文" in input -> assertEquals(listOf("post.jpg"), images)
                    "作者：张三" in input -> assertTrue(images.isEmpty())
                    "网页原文" in input -> assertTrue(images.isEmpty())
                    else -> {
                        assertEquals(ENTITY_PROMPT, prompt)
                        assertEquals(listOf("local-wall.jpg", "local-scene.jpg"), images)
                    }
                }
                DistillCompletion(draft)
            })
        val distiller = ChaosDistiller({ config }, video, complete = { target, _, _, _, _, _ ->
            assertEquals("", target.fastModel)
            sent += target.model
            """{"s":"合成摘要","tags":[],"todos":[],"send":"合成摘要"}"""
        })
        val entries = listOf(
            note.copy(mediaType = "TEXT", content = "一段足够长的合成文字用于测试纯文本提纯。"),
            note.copy(mediaType = "IMAGE", content = ""),
            note.copy(id = "screen-fixture", mediaType = "IMAGE", content = "屏幕正文"),
            note.copy(mediaType = "VIDEO", content = "本地视频"),
            note.copy(content = socialImage),
            note.copy(content = ordinaryLink),
            note,
        )
        for (entry in entries) {
            val result = distiller.distill(entry) { "fixture-jpeg" }
            assertTrue("${entry.mediaType} ${entry.content}: $result", result is ChaosDistillResult.Done)
            val payload = (result as ChaosDistillResult.Done).payload(entry, "/private/grid.jpg")
            assertTrue(payload.content.isNotBlank())
            assertNull(payload.coverImagePath)
        }
        assertEquals(entries.size, sent.count { it == config.model })
        assertEquals(0, sent.count { it == config.fastModel })
    }

    @Test fun basicTierUsesOnlyOneBudgetedImageAndRechecksConsent() = runBlocking {
        val basic = config.copy(deepMediaEnabled = false)
        var current = basic
        val panorama = files.newFile("budget.jpg")
        var sent = 0
        val distiller = VideoDistiller({ current }, { "标题\n原文" },
            resolve = { ResolvedMedia(ResolvedMediaType.VIDEO, video = MediaSource("https://fixture.bilivideo.com/fixture.mp4")) },
            prepareVisuals = { _, _, _, _ -> DistillVisuals(panoramas = listOf(panorama)) },
            encodeImage = { _, edge -> assertEquals(336, edge); "fixture" },
            complete = { target, prompt, input, images, maxTokens, low ->
                sent++
                assertEquals(basic.model, target.model)
                assertTrue(low)
                assertEquals(1, images.size)
                assertTrue(prompt.toByteArray().size + input.toByteArray().size + 256 + REQUEST_FRAMING_TOKENS + maxTokens < 800)
                DistillCompletion(draft)
            })
        distiller.distill(note, url)
        assertEquals(1, sent)
        current = basic.copy(model = "", fastModel = "available-fast")
        assertTrue(runCatching { distiller.distill(note, url) }.exceptionOrNull()?.message.orEmpty().contains("主脑"))
        assertEquals(1, sent)
        var connectionsRead = 0
        val changed = VideoDistiller({ if (connectionsRead++ == 0) basic else basic.copy(workspaceId = "different") },
            { "标题\n原文" }, resolve = {
                ResolvedMedia(ResolvedMediaType.VIDEO, softSubtitle = "字幕原文".repeat(12))
            },
            complete = { _, _, _, _, _, _ -> error("changed workspace must never receive data") })
        assertTrue(runCatching { changed.distill(note, url) }.exceptionOrNull()?.message.orEmpty().contains("授权已变更"))
    }

    @Test fun longTranscriptMapsInOrderWithTwoConcurrentRequestsThenReduces() = runBlocking {
        val text = (0 until 500).joinToString("") { "合成实体${it.toString().padStart(3, '0')}和具体论点".padEnd(49, '字') + "。" }
        val maps = mutableListOf<String>()
        var active = 0
        var peak = 0
        var reduces = 0
        val distiller = VideoDistiller({ config }, { error("unexpected page fallback") },
            resolve = { ResolvedMedia(ResolvedMediaType.VIDEO, softSubtitle = text) },
            prepareVisuals = { _, _, _, _ -> error("soft subtitles need no slicing") },
            complete = { target, prompt, input, images, maxTokens, lowDetail ->
                assertEquals(config.model, target.model)
                assertEquals("", target.fastModel)
                assertEquals(4096, maxTokens)
                assertTrue(images.isEmpty())
                assertFalse(lowDetail)
                when (prompt) {
                    MAP_PROMPT -> {
                        val chunk = input.substringAfter('<').substringAfter('>').substringBeforeLast("</软字幕>").trim()
                        maps.add(chunk)
                        active++
                        peak = maxOf(peak, active)
                        runBlocking { delay(50) }
                        active--
                        DistillCompletion("提炼：" + chunk.take(8))
                    }
                    REDUCE_PROMPT -> {
                        reduces++
                        assertEquals(0, active)
                        val extracts = Regex("提炼：[^\n]+").findAll(input).map { it.value }.toList()
                        assertEquals(maps.map { "提炼：" + it.take(8) }, extracts)
                        DistillCompletion(draft.replace("延伸条目", "第 1 段：延伸条目"))
                    }
                    else -> error("unexpected prompt")
                }
            })
        val result = distiller.distill(note, url) as ChaosDistillResult.Done
        assertEquals(25_000, text.length)
        assertEquals(TranscriptChunker.split(text), maps)
        assertEquals(2, peak)
        assertEquals(1, reduces)
        assertFalse("第 1 段" in result.derived.toMarkdown())
    }

    @Test fun xhsVideoPostWithoutStreamFailsInsteadOfImageFallback() = runBlocking {
        val page = "https://www.xiaohongshu.com/explore/fixture"
        val entry = note.copy(content = page)
        var calls = 0
        val extractJson = """{
            "title":"封面标题","description":"#热词","isVideoPost":true,
            "imageUrls":["https://img.xhscdn.com/n/1.jpg"],"videoStreamUrl":""
        }"""
        val distiller = VideoDistiller({ config }, { error("unexpected metadata fallback") },
            resolve = { error("page resolve must not run") },
            prepareVisuals = { _, _, _, _ ->
                calls++
                DistillVisuals(imageCollage = files.newFile("should-not-run.jpg"))
            },
            complete = { _, _, _, _, _, _ -> calls++; DistillCompletion(draft) })
        val blocked = distiller.distill(entry, page, DirectMediaPayload(page, pageExtractJson = extractJson))
        assertTrue(blocked is ChaosDistillResult.Failed)
        assertTrue((blocked as ChaosDistillResult.Failed).error.contains("未捕获到可下载视频流"))
        assertEquals(0, calls)
    }

    @Test fun xhsDirectVideoStreamEntersDownloadPipeline() = runBlocking {
        val page = "https://www.xiaohongshu.com/explore/fixture"
        val mediaUrl = "https://sns-video-bd.xhscdn.com/fixture.mp4"
        val extractJson = """{"title":"标题","description":"正文","isVideoPost":true,"videoStreamUrl":"$mediaUrl"}"""
        var downloaded = false
        val distiller = VideoDistiller({ config }, { error("unexpected metadata fallback") },
            resolve = { error("page resolve must not run") },
            downloadTrack = { source, _, _, _ ->
                downloaded = true
                assertEquals(mediaUrl, source.url)
                files.newFile("foreground.mp4")
            },
            prepareVisuals = { _, _, _, _ -> DistillVisuals(panoramas = listOf(files.newFile("foreground.jpg"))) },
            encodeImage = { _, _ -> "evidence" },
            transcriptRouter = UnifiedTranscriptRouter(
                LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready("口播".repeat(90)) },
            ),
            complete = { _, _, _, _, _, _ -> DistillCompletion(draft) })
        assertTrue(distiller.distill(note.copy(content = page), page, DirectMediaPayload(page, pageExtractJson = extractJson)) is ChaosDistillResult.Done)
        assertTrue(downloaded)
    }

    @Test fun douyinVideoWithoutAsrRejectsMetadataDistill() = runBlocking {
        val page = "https://www.douyin.com/video/fixture"
        var calls = 0
        val distiller = VideoDistiller({ config }, { error("unexpected metadata fallback") },
            resolve = {
                ResolvedMedia(
                    ResolvedMediaType.VIDEO, "标题", "简介",
                    video = MediaSource("https://v.douyinvod.com/fixture.mp4"),
                )
            },
            prepareVisuals = { _, _, _, _ -> DistillVisuals(panoramas = listOf(files.newFile("frame.jpg"))) },
            encodeImage = { _, _ -> "evidence" },
            complete = { _, _, _, _, _, _ -> calls++; DistillCompletion(draft) })
        val result = distiller.distill(note.copy(content = page), page)
        assertTrue(result is ChaosDistillResult.Failed)
        assertTrue((result as ChaosDistillResult.Failed).error.contains("音频转写") ||
            result.error.contains("不能仅凭画面"))
        assertEquals(0, calls)
    }

    @Test fun douyinFallbackVideoRetriesAfterPrimaryProbeFails() = runBlocking {
        val page = "https://www.douyin.com/video/fixture"
        val primary = "https://aweme.snssdk.com/aweme/v1/play/?video_id=primary"
        val fallback = "https://www.iesdouyin.com/aweme/v1/play/?video_id=backup"
        val attempts = mutableListOf<String>()
        val distiller = VideoDistiller({ config }, { error("unexpected metadata fallback") },
            resolve = {
                ResolvedMedia(
                    ResolvedMediaType.VIDEO, "标题", "正文",
                    video = MediaSource(primary),
                    fallbackVideos = listOf(MediaSource(fallback)),
                )
            },
            downloadTrack = { source, _, _, _ ->
                attempts += source.url
                if (source.url == primary) error("HTTP 403")
                files.newFile("douyin-backup.mp4")
            },
            prepareVisuals = { _, _, _, _ -> DistillVisuals(panoramas = listOf(files.newFile("frame.jpg"))) },
            encodeImage = { _, _ -> "evidence" },
            transcriptRouter = UnifiedTranscriptRouter(
                LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready("口播".repeat(90)) },
            ),
            complete = { _, _, _, _, _, _ -> DistillCompletion(draft) })
        assertTrue(distiller.distill(note.copy(content = page), page) is ChaosDistillResult.Done)
        assertEquals(listOf(primary, fallback), attempts)
    }

    @Test fun xhsFallbackVideoRetriesAfterPrimaryForbidden() = runBlocking {
        val page = "https://www.xiaohongshu.com/explore/fixture"
        val primary = "https://sns-video.xhscdn.com/primary.mp4"
        val fallback = "https://sns-video.xhscdn.com/backup.mp4"
        val attempts = mutableListOf<String>()
        val distiller = VideoDistiller({ config }, { error("unexpected metadata fallback") },
            resolve = {
                ResolvedMedia(
                    ResolvedMediaType.VIDEO, "标题", "正文",
                    video = MediaSource(primary),
                    fallbackVideos = listOf(MediaSource(fallback)),
                )
            },
            downloadTrack = { source, _, _, _ ->
                attempts += source.url
                if (source.url == primary) error("HTTP 403")
                files.newFile("backup.mp4")
            },
            prepareVisuals = { _, _, _, _ -> DistillVisuals(panoramas = listOf(files.newFile("frame.jpg"))) },
            encodeImage = { _, _ -> "evidence" },
            transcriptRouter = UnifiedTranscriptRouter(
                LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready("口播".repeat(90)) },
            ),
            complete = { _, _, _, _, _, _ -> DistillCompletion(draft) })
        assertTrue(distiller.distill(note.copy(content = page), page) is ChaosDistillResult.Done)
        assertEquals(listOf(primary, fallback), attempts)
    }

    @Test fun xhsTextOnlyImagePostSkipsDownloadAndDistills() = runBlocking {
        val page = "https://www.xiaohongshu.com/explore/fixture"
        var downloads = 0
        var distilled = false
        val distiller = VideoDistiller({ config }, { error("unexpected page fetch") },
            resolve = {
                ResolvedMedia(ResolvedMediaType.IMAGE_POST, "纯文字标题", "这是一段足够长的纯文字正文", imageUrls = emptyList())
            },
            downloadTrack = { _, _, _, _ -> downloads++; error("should not download") },
            prepareVisuals = { _, _, _, _ -> DistillVisuals() },
            complete = { _, _, input, images, _, _ ->
                distilled = true
                assertTrue("这是一段足够长的纯文字正文" in input)
                assertTrue(images.isEmpty())
                DistillCompletion(draft)
            })
        assertTrue(distiller.distill(note.copy(content = page), page) is ChaosDistillResult.Done)
        assertEquals(0, downloads)
        assertTrue(distilled)
    }

    @Test fun foregroundStateGatesAiAndTheDirectPayloadSkipsPageResolution() = runBlocking {
        val page = "https://www.xiaohongshu.com/explore/fixture"
        val mediaUrl = "https://sns-video-bd.xhscdn.com/fixture.mp4"
        val entry = note.copy(content = page)
        var resolved = 0
        var calls = 0
        val distiller = VideoDistiller({ config }, { error("unexpected metadata fallback") },
            resolve = {
                resolved++
                ResolvedMedia(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, "封面标题", "#热词")
            },
            downloadTrack = { source, _, _, _ ->
                assertEquals(mediaUrl, source.url)
                files.newFile("foreground.mp4")
            },
            transcriptRouter = UnifiedTranscriptRouter(
                LocalMediaTranscriptProvider { _, _, _ -> LocalTranscriptResult.Ready("口播".repeat(90)) },
            ),
            prepareVisuals = { _, source, _, _ ->
                assertEquals(mediaUrl, source.video?.url)
                assertEquals(PlatformMediaResolver.DESKTOP_CHROME_UA, source.video?.headers?.get("User-Agent"))
                assertEquals("cdn_cookie=fixture", source.video?.headers?.get("Cookie"))
                DistillVisuals(panoramas = listOf(files.newFile("foreground.jpg")))
            },
            encodeImage = { _, _ -> "evidence" },
            complete = { _, _, input, _, _, _ ->
                calls++
                assertTrue("口播" in input)
                DistillCompletion(draft)
            })
        val chaos = ChaosDistiller({ config }, distiller)
        assertTrue(chaos.distill(entry) { null } is ChaosDistillResult.NeedsForegroundExtract)
        assertEquals(0, calls)
        assertTrue(chaos.distill(entry, DirectMediaPayload(page, mediaUrl, "cdn_cookie=fixture")) { null } is ChaosDistillResult.Done)
        assertEquals(1, resolved)
        assertEquals(1, calls)
    }

    @Test fun openAiLengthCommitsCompleteFieldsFromThePartialDraft() = runBlocking {
        val partial = """{"title":"播客笔记","s":"张三和李四比较四十二个合成案例并给出详细结论。","points":["保留已完成的案例","截断"""
        val response = sse(JSONObject().put("choices", org.json.JSONArray().put(JSONObject()
            .put("delta", JSONObject().put("content", partial)).put("finish_reason", "length"))).toString(), "[DONE]")
        val connection = mutableListOf<Request>()
        val distiller = VideoDistiller({ config }, { error("unexpected page fallback") },
            resolve = { ResolvedMedia(ResolvedMediaType.VIDEO, softSubtitle = "合成字幕逐字稿正文".repeat(8)) },
            complete = { target, prompt, input, images, maxTokens, lowDetail ->
                DeepSeekClient(target) { Request(it, response).also(connection::add) }
                    .completeMediaDistill(prompt, input, images, maxTokens, lowDetail).getOrThrow()
            })
        val result = distiller.distill(note, url) as ChaosDistillResult.Done
        assertEquals("播客笔记", result.derived.title)
        assertEquals(listOf("保留已完成的案例"), result.derived.points)
        val request = connection.single()
        assertEquals("text/event-stream", request.getRequestProperty("Accept"))
        val body = JSONObject(request.body.toString("UTF-8"))
        assertTrue(body.optBoolean("stream"))
        assertEquals(4096, body.optInt("max_tokens"))
    }

    @Test fun claudeAndGeminiAcceptOnlyConfirmedOutputLimitsWithVisibleText() = runBlocking {
        val text = "张三和李四比较四十二个合成案例并给出详细结论。"
        val claude = ApiConfig(provider = "anthropic", apiKey = "fixture", model = "claude-sonnet-5-5",
            baseUrl = "https://api.anthropic.com")
        val gemini = ApiConfig(provider = "gemini", apiKey = "fixture", model = "gemini-2.5-pro",
            baseUrl = "https://generativelanguage.googleapis.com/v1beta")
        val claudeStream = sse(
            """{"type":"message_start"}""",
            """{"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}""",
            """{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"$text"}}""",
            """{"type":"content_block_stop","index":0}""",
            """{"type":"message_delta","delta":{"stop_reason":"max_tokens"}}""",
            """{"type":"message_stop"}""",
        )
        fun geminiStream(visible: Boolean, reason: String = "MAX_TOKENS") = sse(
            """{"candidates":[{"content":{"parts":[{"text":"$text","thought":${!visible}}]},"finishReason":"$reason"}]}""",
        )
        for ((target, fixture) in listOf(claude to claudeStream, gemini to geminiStream(true))) {
            val client = DeepSeekClient(target) { Request(it, fixture) }
            assertEquals(DistillCompletion(text, truncated = true),
                client.completeMediaDistill("system", "text", emptyList(), 4096, false).getOrThrow())
        }
        for (fixture in listOf(geminiStream(false), geminiStream(true, "SAFETY"))) {
            val client = DeepSeekClient(gemini) { Request(it, fixture) }
            assertTrue(client.completeMediaDistill("system", "text", emptyList(), 4096, false).isFailure)
        }
    }

    private fun sse(vararg frames: String) = frames.joinToString("\n\n", postfix = "\n\n") { "data: $it" }

    @Test fun transportKeepsMainModelAndSendsOnlyImagePartsInAllThreeProtocols() = runBlocking {
        val providers = listOf(
            config to """{"choices":[{"finish_reason":"stop","message":{"content":"ok"}}]}""",
            ApiConfig(provider = "gemini", apiKey = "fixture", model = "gemini-2.5-pro", fastModel = "gemini-2.5-flash",
                baseUrl = "https://generativelanguage.googleapis.com/v1beta") to
                """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"ok"}]}}]}""",
            ApiConfig(provider = "anthropic", apiKey = "fixture", model = "claude-sonnet-5-5", fastModel = "claude-haiku",
                baseUrl = "https://api.anthropic.com") to
                """{"stop_reason":"end_turn","content":[{"type":"text","text":"ok"}]}""",
        )
        for ((target, response) in providers) {
            val connections = mutableListOf<Request>()
            val client = DeepSeekClient(target) { Request(it, response).also(connections::add) }
            assertEquals("ok", client.completeMainDistill("system", "text", listOf("wall", "scene"), 1200, false).getOrThrow())
            val connection = connections.single()
            assertEquals(120_000, connection.readTimeout)
            val body = JSONObject(connection.body.toString("UTF-8"))
            val blocks = when (target.provider) {
                "gemini" -> {
                    assertTrue(connection.url.path.endsWith("/${target.model}:generateContent"))
                    body.getJSONArray("contents").getJSONObject(0).getJSONArray("parts")
                }
                "anthropic" -> {
                    assertEquals(target.model, body.getString("model"))
                    body.getJSONArray("messages").getJSONObject(0).getJSONArray("content")
                }
                else -> {
                    assertEquals(target.model, body.getString("model"))
                    assertEquals(2, body.getJSONArray("messages").length())
                    body.getJSONArray("messages").getJSONObject(1).getJSONArray("content")
                }
            }
            assertEquals(3, blocks.length())
            assertTrue("wall" in blocks.getJSONObject(1).toString() && "scene" in blocks.getJSONObject(2).toString())
            assertFalse("audio" in body.toString() || "audio" in connection.url.path || "whisper" in body.toString())
        }
    }

    private class Request(url: URL, private val response: String) : HttpURLConnection(url) {
        val body = ByteArrayOutputStream()
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun getOutputStream() = body
        override fun getResponseCode() = 200
        override fun getInputStream() = response.byteInputStream()
    }
}
