package com.dspro.android.distill

import com.dspro.android.ai.ChaosDistillResult
import com.dspro.android.ai.ChaosDerived
import com.dspro.android.data.ApiConfig
import com.dspro.android.data.DistillCompletion
import com.dspro.android.data.notes.NoteEntity
import com.dspro.android.data.notes.Wave2SqlFixture
import com.dspro.android.data.notes.chaosCard
import com.dspro.android.media.MAP_PROMPT
import com.dspro.android.media.REDUCE_PROMPT
import com.dspro.android.media.VideoDistiller
import com.dspro.android.media.asr.LocalMediaTranscriptProvider
import com.dspro.android.media.asr.LocalTranscriptCache
import com.dspro.android.media.asr.TranscriptFingerprint
import com.dspro.android.media.asr.UnifiedTranscriptRouter
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LongContentDistillIntegrityTest {
    @get:Rule val files = TemporaryFolder()
    private val title = "节目里的论据"
    private val paragraph = "嘉宾解释 \"带引号的结论\"，并展示反例。"
    private val longBody = List(300) { "$paragraph\n\n**事实**逐项保留。" }.joinToString("\n\n")
    private val url = "https://www.xiaoyuzhoufm.com/episode/fixture"
    private val note = NoteEntity("legacy", "旧播客标题", "", createdAt = 1, updatedAt = 1,
        isChaosEntry = true, mediaType = "LINK", distillStatus = "DONE",
        derivedJson = ChaosDerived.withSourceUrl(null, url))
    private val config = ApiConfig(apiKey = "fixture", model = "main", backgroundAiEnabled = true)

    @Test fun closedJsonEnvelopeCompilesOnAndroidSafeBracePattern() {
        val body = "闭合 JSON 信封末尾花括号须可匹配且正文完整落库。"
        val response = DistillCompletion("""{"title":"$title","content":"$body","tags":[]}""")
        val result = LongContentDraft.finish(response, "备用", url) as ChaosDistillResult.Done
        assertEquals(body, result.payload(note, null).content)
    }

    @Test fun malformedLongJsonKeepsEveryQuoteAndParagraph() {
        assertTrue(longBody.length >= 6000)
        val response = DistillCompletion("""{"title":"$title","content":"$longBody","tags":[]}""")
        val result = LongContentDraft.finish(response, "备用", url) as ChaosDistillResult.Done
        assertEquals(title, result.derived.title)
        assertEquals(longBody, result.payload(note, null).content)
    }

    @Test fun truncatedJsonRetainsOpenContentAndDropsOnlyAnIncompleteEscape() {
        val body = "## 论据\n\n$longBody"
        val encoded = org.json.JSONObject().put("body", body).toString().substringAfter(':').dropLast(2)
        val response = DistillCompletion("""{"title":"$title","content":$encoded\u00""", truncated = true)
        val result = LongContentDraft.finish(response, "备用", url) as ChaosDistillResult.Done
        assertEquals(title, result.derived.title)
        assertEquals(body, result.payload(note, null).content)
    }

    @Test fun markdownSeparatesHeadingAndBodyAndDiscardsProcessText() {
        val body = "## 论证\n\n节目用三组数据呈现反例，结论来自清晰的因果链。"
        val raw = "# $title\n\n$body\n\n<|zh|>\n来源：https://example.test/a\n分段总结"
        val result = LongContentDraft.finish(DistillCompletion(raw), "备用", url) as ChaosDistillResult.Done
        assertEquals(title, result.derived.title)
        assertEquals(body, result.payload(note, null).content)
    }

    @Test fun stitchOverlappingTailWithoutDuplicatingWords() {
        val existing = "作品展映《热舞》系列，作者为"
        val continuation = "作者为 Deborah Levy。"
        val merged = TruncatedDraftStitcher.stitchTruncatedContinuation(existing, continuation)
        assertEquals("作品展映《热舞》系列，作者为 Deborah Levy。", merged)
    }

    @Test fun stitchJoinsWithoutOverlapAndStripsFenceLead() {
        val merged = TruncatedDraftStitcher.stitchTruncatedContinuation("段落一结束。", "```markdown\n段落二继续。")
        assertEquals("段落一结束。段落二继续。", merged)
        val plain = TruncatedDraftStitcher.stitchTruncatedContinuation("首段", "次段")
        assertEquals("首段次段", plain)
    }

    @Test fun truncatedReduceAutoContinuesAndCapsAtTwoRounds() = runBlocking {
        var reduceCalls = 0
        var continueCalls = 0
        val tail = "展映系列，作者为"
        val cache = cachedTranscript()
        val result = distiller(cache) { prompt ->
            when (prompt) {
                MAP_PROMPT -> DistillCompletion("提炼要点保留实体名称。")
                REDUCE_PROMPT -> when (++reduceCalls) {
                    1 -> DistillCompletion("# $title\n\n$tail", truncated = true)
                    2 -> DistillCompletion("作者为 Deborah Levy。", truncated = true)
                    else -> {
                        continueCalls++
                        DistillCompletion("并总结全书结构。", truncated = false)
                    }
                }
                else -> error("unexpected prompt")
            }
        }.distill(note, url) as ChaosDistillResult.Done
        val body = result.payload(note, null).content
        assertTrue(body.contains("Deborah Levy"))
        assertTrue(body.contains("全书结构"))
        assertEquals(3, reduceCalls)
        assertEquals(1, continueCalls)
    }

    @Test fun continuationNetworkFailureKeepsMergedDraft() = runBlocking {
        val cache = cachedTranscript()
        var reduceCalls = 0
        val partial = "# $title\n\n${"作者为 Deborah Levy，梳理展映结构与叙事节奏。".repeat(4)}"
        val result = distiller(cache) { prompt ->
            when (prompt) {
                MAP_PROMPT -> DistillCompletion("实体 Deborah Levy。")
                REDUCE_PROMPT -> when (++reduceCalls) {
                    1 -> DistillCompletion(partial, truncated = true)
                    2 -> throw IOException("fixture network")
                    else -> error("unexpected")
                }
                else -> error("unexpected")
            }
        }.distill(note, url) as ChaosDistillResult.Done
        assertTrue(result.payload(note, null).content.contains("Deborah Levy"))
    }

    @Test fun emptyReduceCommitsMapBodyInOrderAndPreservesItsTail() = runBlocking {
        val cache = cachedTranscript()
        val extracts = listOf("第一组数据记录主持人的研究过程，并说明如何控制变量。", "第二组数据报告了嘉宾复核后的详细结果和限制。")
        var index = 0
        val result = distiller(cache) { prompt ->
            if (prompt == MAP_PROMPT) DistillCompletion(extracts[index++])
            else {
                assertEquals(REDUCE_PROMPT, prompt)
                DistillCompletion("# $title")
            }
        }.distill(note, url) as ChaosDistillResult.Done
        assertEquals(title, result.derived.title)
        assertEquals(extracts.joinToString("\n\n"), result.payload(note, null).content)
    }

    @Test fun emptyMapAndReduceFailAndLegacyRetryUsesCacheWithoutDownloading() = runBlocking {
        val cache = cachedTranscript()
        val failed = distiller(cache) { DistillCompletion("https://example.test/draft") }.distill(note, url)
        assertEquals(ChaosDistillResult.Failed(EMPTY_DISTILLED_BODY), failed)
        assertNotNull(cache.getForCapture("${TranscriptFingerprint.remote(url)}:${note.id}"))

        val recovered = distiller(cache) { prompt ->
            if (prompt == MAP_PROMPT) DistillCompletion(paragraph)
            else DistillCompletion("# $title\n\n$longBody")
        }.distill(note, url) as ChaosDistillResult.Done
        val payload = recovered.payload(note, null)
        Wave2SqlFixture().use { db ->
            db.execute("INSERT INTO notes(id,title,content,pinned,createdAt,updatedAt,isChaosEntry,distillStatus) VALUES ('legacy','旧播客标题','',0,1,1,1,'PENDING')")
            db.update("saveMediaDistill", "id" to note.id, "expectedTitle" to note.title, "expectedContent" to "",
                "title" to payload.title, "content" to payload.content, "hash" to "fixture", "summary" to payload.summary,
                "derivedJson" to recovered.derived.encode(), "updatedAt" to 2L)
            assertEquals("DONE", db.value("SELECT distillStatus FROM notes WHERE id='legacy'"))
            assertEquals(longBody, db.value("SELECT content FROM notes WHERE id='legacy'"))
        }
        assertEquals(UnifiedNotePayload.preview(longBody), note.copy(content = payload.content).chaosCard().previewText)
    }

    private fun cachedTranscript(): LocalTranscriptCache {
        val cache = LocalTranscriptCache(files.newFolder())
        val key = TranscriptFingerprint.remote("https://example.test/audio.mp3")
        assertTrue(cache.put(key, "口述案例、日期、数字和可核对证据。".repeat(600),
            "${TranscriptFingerprint.remote(url)}:${note.id}"))
        return cache
    }

    private fun distiller(cache: LocalTranscriptCache, answer: (String) -> DistillCompletion) = VideoDistiller(
        { config }, { error("cache hit should skip page extraction") },
        transcriptRouter = UnifiedTranscriptRouter(LocalMediaTranscriptProvider { _, _, _ -> error("cache hit should skip ASR") }, cache),
        resolvePodcast = { _, _ -> error("cache hit should skip podcast resolution") },
        downloadPodcast = { _, _ -> error("cache hit should skip download") },
        complete = { _, prompt, _, _, _, _ -> answer(prompt) },
    )
}
