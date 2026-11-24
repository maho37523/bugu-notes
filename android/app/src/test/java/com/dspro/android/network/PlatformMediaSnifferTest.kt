package com.dspro.android.network

import com.dspro.android.media.PlatformMediaResolver
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PlatformMediaSnifferTest {
    @Test
    fun classifiesStreamsAndBlocksNoise() {
        assertNull(PlatformMediaSniffer.classifyStream(
            SocialPlatform.DOUYIN, "https://v3.douyinvod.com/ads/sample.mp4", "video/mp4", 4_096,
        ))
        assertEquals(
            StreamKind.VIDEO,
            PlatformMediaSniffer.classifyStream(
                SocialPlatform.DOUYIN, "https://v3.douyinvod.com/abc/file.mp4", "video/mp4", 120_000,
            ),
        )
        assertEquals(
            StreamKind.VIDEO,
            PlatformMediaSniffer.classifyStream(SocialPlatform.DOUYIN, "https://v.douyinvod.com/real.mp4"),
        )
        assertEquals(
            StreamKind.VIDEO,
            PlatformMediaSniffer.classifyStream(SocialPlatform.DOUYIN, "https://v.zjcdn.com/stream.mp4"),
        )
        assertTrue(PlatformMediaSniffer.DOUYIN_PAGE_SNAPSHOT_JS.contains("hitChallenge"))
        assertTrue(PlatformMediaSniffer.XHS_PAGE_SNAPSHOT_JS.contains("isVideoPost"))
        assertTrue(PlatformMediaSniffer.XHS_PAGE_SNAPSHOT_JS.contains("h264"))
        assertTrue(PlatformMediaSniffer.XHS_PAGE_SNAPSHOT_JS.contains("noteType"))
        assertTrue(PlatformMediaSniffer.XHS_PAGE_SNAPSHOT_JS.contains("videoStreamUrls"))
        assertNull(PlatformMediaSniffer.classifyStream(
            SocialPlatform.DOUYIN, "blob:https://www.douyin.com/temporary",
        ))
    }

    @Test
    fun packsCaptureHeadersForDownloader() {
        val packed = PlatformMediaSniffer.packCapture(
            "https://v.douyinvod.com/real.mp4",
            cookie = "sessionid=fixture",
            userAgent = "fixture-mobile",
            referer = "https://www.douyin.com/video/42",
        )
        assertEquals("fixture-mobile", packed.headers["User-Agent"])
        assertEquals("https://www.douyin.com/video/42", packed.headers["Referer"])
        assertEquals("sessionid=fixture", packed.headers["Cookie"])
    }

    @Test
    fun xhsPageSnapshotBlocksImageRaceUntilHttpStreamArrives() {
        val page = "https://www.xiaohongshu.com/explore/id"
        val videoMeta = """{
            "title":"纸面笔记","description":"#热词 要点","isVideoPost":true,
            "imageUrls":["https://img.xhscdn.com/n/1.jpg"],
            "videoStreamUrl":"blob:https://www.xiaohongshu.com/temporary"
        }"""
        val snapshot = requireNotNull(PlatformMediaSniffer.parseXhsPageSnapshot(videoMeta))
        assertTrue(snapshot.isVideoPost)
        assertNull(snapshot.videoStreamUrl)
        assertFalse(PlatformMediaSniffer.xhsMayCaptureImageSnapshot(snapshot))
        val merged = videoMeta.replace("blob:https://www.xiaohongshu.com/temporary", "https://media.xhscdn.com/frame.mp4")
        val ready = requireNotNull(PlatformMediaSniffer.parseXhsPageSnapshot(merged))
        assertEquals("https://media.xhscdn.com/frame.mp4", ready.videoStreamUrl)
        val textPost = """{"title":"图文","description":"正文","isVideoPost":false,"imageUrls":["https://img.xhscdn.com/n/1.jpg"]}"""
        val imageReady = requireNotNull(PlatformMediaSniffer.parseXhsPageSnapshot(textPost))
        assertTrue(PlatformMediaSniffer.xhsMayCaptureImageSnapshot(imageReady))
        assertNull(GhostSnifferParser.parse(videoMeta, SocialPlatform.XHS, page)?.videoStreamUrl)
    }

    @Test
    fun balancedJsonExtractsXhsStateAndToleratesMalformedHtml() {
        val html = """
            <html><script>window.__INITIAL_STATE__ = {"note":{"noteDetailMap":{"n1":{"note":{"title":"纸面","desc":"正文","type":"normal","imageList":[{"urlDefault":"https://img.xhscdn.com/1.jpg"}]}}}}}</script></html>
        """.trimIndent()
        val root = requireNotNull(PlatformMediaSniffer.parseXhsInitialState(html))
        assertEquals("纸面", root.getJSONObject("note").getJSONObject("noteDetailMap")
            .getJSONObject("n1").getJSONObject("note").getString("title"))
        val broken = "prefix { \"a\": 1, \"b\": undefined } trailing"
        assertNull(PlatformMediaSniffer.extractBalancedJson(broken, startIndex = broken.length))
        val inner = requireNotNull(PlatformMediaSniffer.extractBalancedJson(broken))
        assertTrue(inner.contains("\"a\""))
    }
}