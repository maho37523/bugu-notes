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
            when {
                url.path == "/watch" -> fixtureResponse(url, watchPageHtml())
                url.path == "/youtubei/v1/player" -> CapturingPostConnection(url, innerTubePlayer(), bodies)
                else -> FixtureConnection(url, "<transcript/>")
            }
        }))
        fetcher.fetch("https://youtu.be/abcdefghijk")
        val json = JSONObject(bodies.first { it.contains("videoId") })
        val client = json.getJSONObject("context").getJSONObject("client")
        assertEquals("US", client.getString("gl"))
        assertEquals("zh-CN", client.getString("hl"))
        assertTrue(json.optBoolean("contentCheckOk"))
        assertTrue(json.optBoolean("racyCheckOk"))
    }

    @Test fun watchExtractsApiKeyVisitorAndPlayerUrl() = runBlocking {
        val requests = mutableListOf<URL>()
        val headers = mutableListOf<Map<String, String>>()
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            when {
                url.path == "/watch" -> fixtureResponse(url, watchPageHtml(apiKey = "k-fixture", visitor = "v-fixture"))
                url.path == "/youtubei/v1/player" -> {
                    requests += url
                    CapturingPostConnection(
                        url,
                        """{"playabilityStatus":{"status":"ERROR"}}""",
                        mutableListOf(),
                        headers,
                    )
                }
                else -> error(url.path)
            }
        }))
        fetcher.fetch("https://www.youtube.com/watch?v=abcdefghijk")
        assertTrue(requests.first().query.contains("key=k-fixture"))
        assertEquals("v-fixture", headers.first()["X-Goog-Visitor-Id"])
    }

    @Test fun androidVrClientUsesExpectedHeadersAndDeviceContext() = runBlocking {
        val bodies = mutableListOf<String>()
        val headerNames = mutableListOf<Map<String, String>>()
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            when {
                url.path == "/watch" -> fixtureResponse(url, watchPageHtml())
                url.path == "/youtubei/v1/player" -> CapturingPostConnection(
                    url,
                    """{"playabilityStatus":{"status":"ERROR"}}""",
                    bodies,
                    headerNames,
                )
                else -> error(url.path)
            }
        }))
        fetcher.fetch("https://www.youtube.com/watch?v=abcdefghijk")
        val json = JSONObject(bodies.first())
        val client = json.getJSONObject("context").getJSONObject("client")
        assertEquals("ANDROID_VR", client.getString("clientName"))
        assertEquals("1.71.26", client.getString("clientVersion"))
        assertEquals("US", client.getString("gl"))
        assertEquals("zh-CN", client.getString("hl"))
        assertEquals("Oculus", client.getString("deviceMake"))
        assertEquals(32, client.optInt("androidSdkVersion"))
        assertEquals("28", headerNames.first()["X-YouTube-Client-Name"])
        assertEquals("1.71.26", headerNames.first()["X-YouTube-Client-Version"])
    }

    @Test fun youtubeRanksLanguagesThenManualAndSkipsEmptyPreferredTrack() = runBlocking {
        val hits = mutableListOf<String>()
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            hits += url.path + url.query.orEmpty()
            when {
                url.path == "/watch" -> fixtureResponse(url, watchPageHtml())
                url.path == "/youtubei/v1/player" -> fixtureResponse(url, innerTubePlayer(tracks = listOf(
                    track("en", "https://www.youtube.com/en"),
                    track("zh-Hant", "https://www.youtube.com/hant"),
                    track("zh-Hans", "https://www.youtube.com/auto", kind = "asr"),
                    track("zh-Hans", "https://www.youtube.com/empty"),
                    track("zh-Hans", "https://www.youtube.com/manual?fmt=srv3&x=1"),
                )))
                url.path == "/empty" -> fixtureResponse(url, "<transcript/>")
                url.path == "/manual" -> fixtureResponse(url, """<transcript><text start="1.2">书名 &amp; 作者</text><text start="4.1">第 &#x4E09; 版</text></transcript>""")
                else -> error("Unexpected path: ${url.path}")
            }
        }))
        val result = fetcher.fetch("https://youtu.be/abcdefghijk")
        assertTrue(hits.any { it.startsWith("/youtubei/v1/player") })
        assertFalse(hits.any { it.contains("fmt=srv3") })
        assertEquals("[00:01] 书名 & 作者\n[00:04] 第 三 版", result.transcript)
        assertEquals("课程原文", result.pageText)
        assertEquals("字幕 } 标题", result.title)
    }

    @Test fun innerTubeVrAudioTrackBindsMatchingUserAgent() = runBlocking {
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            when {
                url.path == "/watch" -> fixtureResponse(url, watchPageHtml())
                url.path == "/youtubei/v1/player" -> fixtureResponse(url, innerTubePlayer(audioUrl = "https://r1---sn.googlevideo.com/audio.mp4"))
                else -> error(url.path)
            }
        }))
        val result = fetcher.fetch("https://www.youtube.com/watch?v=abcdefghijk")
        assertEquals(
            "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            result.audio?.headers?.get("User-Agent"),
        )
    }

    @Test fun loginRequiredSurfacesBotCheckInsteadOfSilentEmpty() = runBlocking {
        val fetcher = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            when {
                url.path == "/watch" -> fixtureResponse(url, watchPageHtml())
                else -> fixtureResponse(url, """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Sign in to confirm"}}""")
            }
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
        assertEquals(
            "https://www.youtube.com/caption?lang=zh",
            SoftSubtitleFetcher.cleanCaptionUrl("https://www.youtube.com/caption?fmt=srv3&lang=zh"),
        )
    }

    @Test fun malformedPlayerFallsBackToPageAndCancellationPropagates() = runBlocking {
        val broken = SoftSubtitleFetcher(HttpRedirectClient(checkHost = {}, open = { url ->
            when {
                url.path == "/watch" -> fixtureResponse(url, """<title>可用页面</title><meta name="description" content="页面原文"><script>var ytInitialPlayerResponse = {"x" :</script>""")
                url.path == "/youtubei/v1/player" -> fixtureResponse(url, """{"playabilityStatus":{"status":"ERROR"}}""")
                else -> fixtureResponse(url, """<title>可用页面</title>""")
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

    private fun watchPageHtml(apiKey: String = "fixture-key", visitor: String = "fixture-visitor") =
        """<html><body>"INNERTUBE_API_KEY":"$apiKey","VISITOR_DATA":"$visitor"</body></html>"""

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
        private val responseBody: String,
        private val bodies: MutableList<String>,
        private val headers: MutableList<Map<String, String>> = mutableListOf(),
        body: String = responseBody,
    ) : FixtureConnection(url, body) {
        private val capturedHeaders = linkedMapOf<String, String>()

        override fun setRequestProperty(key: String, value: String) {
            capturedHeaders[key] = value
        }

        override fun getOutputStream() = object : ByteArrayOutputStream() {
            override fun close() {
                bodies += toString(Charsets.UTF_8)
                headers += capturedHeaders.toMap()
                super.close()
            }
        }

        override fun getInputStream() = responseBody.byteInputStream(Charsets.UTF_8)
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