package com.dspro.android.media

import com.dspro.android.domain.media.SoftTranscriptFailureCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class SoftSubtitleFetcherTest {
    @Test fun innerTubeRequestUsesUsRegionAndChineseLocale() = runBlocking {
        val bodies = mutableListOf<String>()
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            when (url.path) {
                "/youtubei/v1/player" -> CapturingPostConnection(url, innerTubePlayer(), bodies)
                else -> FixtureConnection(url, "<transcript/>")
            }
        }))
        fetcher.fetch("https://youtu.be/abcdefghijk")
        val json = JSONObject(bodies.first { it.contains("videoId") })
        val client = json.getJSONObject("context").getJSONObject("client")
        assertEquals("US", client.getString("gl"))
        assertEquals("zh-CN", client.getString("hl"))
    }

    @Test fun youtubeRanksLanguagesThenManualAndSkipsEmptyPreferredTrack() = runBlocking {
        val hits = mutableListOf<String>()
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            hits += url.path
            when (url.path) {
                "/youtubei/v1/player" -> fixtureResponse(url, innerTubePlayer(tracks = listOf(
                    track("en", "https://www.youtube.com/en"),
                    track("zh-Hant", "https://www.youtube.com/hant"),
                    track("zh-Hans", "https://www.youtube.com/auto", kind = "asr"),
                    track("zh-Hans", "https://www.youtube.com/empty"),
                    track("zh-Hans", "https://www.youtube.com/manual"),
                )))
                "/empty" -> fixtureResponse(url, "<transcript/>")
                "/manual" -> fixtureResponse(url, """<transcript><text start="1.2">书名 &amp; 作者</text><text start="4.1">第 &#x4E09; 版</text></transcript>""")
                else -> error("Unexpected path: ${url.path}")
            }
        }))
        val result = fetcher.fetch("https://youtu.be/abcdefghijk")
        assertTrue(hits.any { it == "/youtubei/v1/player" })
        assertEquals("[00:01] 书名 & 作者\n[00:04] 第 三 版", result.transcript)
        assertEquals("课程原文", result.pageText)
        assertEquals("字幕 } 标题", result.title)
    }

    @Test fun innerTubeAudioTrackBindsMatchingUserAgent() = runBlocking {
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            when (url.path) {
                "/youtubei/v1/player" -> fixtureResponse(url, innerTubePlayer(audioUrl = "https://r1---sn.googlevideo.com/audio.mp4"))
                else -> error(url.path)
            }
        }))
        val result = fetcher.fetch("https://www.youtube.com/watch?v=abcdefghijk")
        assertEquals("com.google.android.youtube/19.09.37 (Linux; U; Android 11) gzip", result.audio?.headers?.get("User-Agent"))
    }

    @Test fun loginRequiredSurfacesBotCheckInsteadOfSilentEmpty() = runBlocking {
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            fixtureResponse(url, """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm"}}""")
        }))
        val result = fetcher.fetch("https://www.youtube.com/watch?v=abcdefghijk")
        assertEquals(SoftTranscriptFailureCode.BOT_CHECK, result.failureCode)
        assertTrue(result.userFacingFailure()?.contains("人机验证") == true)
    }

    @Test fun networkFailureSurfacesDiagnosticCode() = runBlocking {
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = { throw java.net.UnknownHostException("fixture-host") }))
        val result = fetcher.fetch("https://www.youtube.com/watch?v=abcdefghijk")
        assertEquals(SoftTranscriptFailureCode.NETWORK_ERROR, result.failureCode)
        assertTrue(result.userFacingFailure()?.contains("代理") == true)
    }

    @Test fun youtubeParsesJson3AndRejectsExternalEntities() {
        val json = """{"events":[{"tStartMs":123,"segs":[{"utf8":"第 1 章"},{"utf8":"\n导读"}]},{"segs":[{"utf8":"&quot;书名&quot;"}]}]}"""
        assertEquals("第 1 章 导读 \"书名\"", SoftSubtitleFetcher.parseYouTubeCaptions(json))
        assertEquals("", SoftSubtitleFetcher.parseYouTubeCaptions(
            """<!DOCTYPE text [<!ENTITY ext SYSTEM "file:///fixture">]><text>&ext;</text>"""))
    }

    @Test fun malformedPlayerFallsBackToPageAndCancellationPropagates() = runBlocking {
        val broken = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            when (url.path) {
                "/youtubei/v1/player" -> fixtureResponse(url, """{"playabilityStatus":{"status":"ERROR"}}""")
                else -> fixtureResponse(url, """<title>可用页面</title><meta name="description" content="页面原文"><script>var ytInitialPlayerResponse = {"x" :</script>""")
            }
        }))
        val url = "https://www.youtube.com/watch?v=abcdefghijk"
        val result = broken.fetch(url)
        assertEquals("", result.transcript)
        assertEquals("可用页面", result.title)
        assertEquals("页面原文", result.pageText)
        val cancelled = SoftSubtitleFetcher(HttpRedirectClient(checkHost = { throw CancellationException("fixture") }))
        assertTrue(runCatching { cancelled.fetch(url) }.exceptionOrNull() is CancellationException)
    }

    private fun track(lang: String, url: String, kind: String = "") = JSONObject()
        .put("languageCode", lang)
        .put("baseUrl", url)
        .put("kind", kind)

    private fun innerTubePlayer(
        tracks: List<JSONObject> = emptyList(),
        audioUrl: String? = null,
    ): String {
        val captions = JSONObject().put(
            "playerCaptionsTracklistRenderer",
            JSONObject().put("captionTracks", org.json.JSONArray(tracks)),
        )
        val adaptive = audioUrl?.let {
            org.json.JSONArray(listOf(JSONObject().put("mimeType", "audio/mp4").put("url", it).put("bitrate", 120_000)))
        }
        return JSONObject()
            .put("playabilityStatus", JSONObject().put("status", "OK"))
            .put("videoDetails", JSONObject()
                .put("title", "字幕 } 标题")
                .put("shortDescription", "课程原文")
                .put("lengthSeconds", "120"))
            .put("captions", captions)
            .put("streamingData", JSONObject().put("adaptiveFormats", adaptive ?: org.json.JSONArray()))
            .toString()
    }

    private class CapturingPostConnection(
        url: URL,
        body: String,
        private val sink: MutableList<String>,
    ) : FixtureConnection(url, body) {
        override fun getOutputStream() = object : ByteArrayOutputStream() {
            override fun close() {
                sink += toString(Charsets.UTF_8)
                super.close()
            }
        }
    }

    private open class FixtureConnection(url: URL, private val body: String, private val status: Int = 200) : HttpURLConnection(url) {
        private var method: String = "GET"
        override fun connect() = Unit
        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun setRequestMethod(method: String) { this.method = method }
        override fun getRequestMethod() = method
        override fun getResponseCode() = status
        override fun getInputStream() = body.byteInputStream(Charsets.UTF_8)
        override fun getOutputStream() = ByteArrayOutputStream()
    }

    private fun fixtureResponse(url: URL, body: String, status: Int = 200) = FixtureConnection(url, body, status)
}