package com.dspro.android.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URI

class GhostSnifferParserTest {
    @Test fun douyinAcceptsCommonCdnHostsForMediaRedirects() {
        val samples = listOf(
            "https://v5-cold.douyincdn.com/aweme/a.mp4",
            "https://v3-byte.bytevcloud.com/aweme/a.mp4",
            "https://v26-default.365yg.com/video/a.mp4",
            "https://v9-default.ixigua.com/video/a.mp4",
        )
        for (url in samples) {
            assertTrue(SocialPlatform.DOUYIN.acceptsResource(URI(url)))
        }
    }

    @Test fun routesOnlyKnownPlatformsAndTheirShortLinks() {
        assertEquals(SocialPlatform.DOUYIN, GhostSnifferParser.platform("https://v.douyin.com/item"))
        assertEquals(SocialPlatform.DOUYIN, GhostSnifferParser.platform("https://www.iesdouyin.com/share/item"))
        assertEquals(SocialPlatform.XHS, GhostSnifferParser.platform("https://xhslink.com/a/item"))
        assertEquals(SocialPlatform.XHS, GhostSnifferParser.platform("https://xhslink.cn/o/4lUuSfENr5h"))
        assertEquals(SocialPlatform.XHS, GhostSnifferParser.platform("http://xhslink.cn/o/4lUuSfENr5h"))
        val shared = "长按复制此条消息，http://xhslink.cn/o/4lUuSfENr5h，赶紧去小红书看看吧！"
        val link = requireNotNull(com.dspro.android.distill.GeneratedNoteText.firstUrl(shared))
        assertEquals("http://xhslink.cn/o/4lUuSfENr5h", link)
        assertEquals(SocialPlatform.XHS, GhostSnifferParser.platform(link))
        assertEquals(SocialPlatform.BILIBILI, GhostSnifferParser.platform("https://b23.tv/item"))
        assertNull(GhostSnifferParser.platform("https://example.org/news"))
        assertNull(GhostSnifferParser.platform("https://v.douyin.com.example.org/item"))
        assertNull(GhostSnifferParser.platform("https://b23.tv@example.org/item"))
    }

    @Test fun parsesHttpMediaAndCapsDeduplicatedImages() {
        val images = (1..12).joinToString { "\"https://img.xhscdn.com/n/$it.jpg\"" }
        val base = """{
            "title":"纸面笔记","description":"训练日常",
            "videoStreamUrl":"https://media.xhscdn.com/frame.mp4",
            "imageUrls":["blob:https://www.xiaohongshu.com/a","https://img.xhscdn.com/avatar/a.jpg",
                "https://img.xhscdn.com/n/1.jpg", $images],
            "coverUrl":"https://img.xhscdn.com/cover.jpg"
        }"""
        val page = "https://www.xiaohongshu.com/explore/id"
        val result = requireNotNull(GhostSnifferParser.parse(base, SocialPlatform.XHS, page))
        assertEquals("纸面笔记", result.title)
        assertEquals("训练日常", result.description)
        assertEquals("https://media.xhscdn.com/frame.mp4", result.videoStreamUrl)
        assertEquals((1..9).map { "https://img.xhscdn.com/n/$it.jpg" }, result.imageUrls)
        assertEquals("https://img.xhscdn.com/cover.jpg", result.coverUrl)
        assertEquals(page, result.refererUrl)
        assertFalse(result.hitLoginWall)
        assertNull(GhostSnifferParser.parse(base.replace("https://media.xhscdn.com/frame.mp4", "blob:local"),
            SocialPlatform.XHS, page)?.videoStreamUrl)
        assertNull(GhostSnifferParser.parse("null", SocialPlatform.XHS, page))
    }

    @Test fun keepsNoteTypeAndMultiStreamUrlsFromSnapshot() {
        val json = """{
            "title":"标题","description":"#标签","noteType":"video","isVideoPost":true,
            "videoStreamUrls":["http://sns-video.xhscdn.com/primary.mp4","https://sns-video.xhscdn.com/backup.mp4"],
            "videoStreamUrl":"http://sns-video.xhscdn.com/primary.mp4"
        }"""
        val snapshot = requireNotNull(com.dspro.android.media.XhsPostClassifier.parseXhsPageSnapshot(json))
        assertTrue(snapshot.isVideoPost)
        assertEquals("http://sns-video.xhscdn.com/primary.mp4", snapshot.videoStreamUrl)
    }

    @Test fun keepsVideoPostMarkerInSnapshotPayloadForDownstreamGate() {
        val json = """{"title":"标题","description":"#标签","isVideoPost":true,"videoStreamUrl":"","imageUrls":["https://img.xhscdn.com/n/1.jpg"]}"""
        val page = "https://www.xiaohongshu.com/explore/id"
        val parsed = requireNotNull(GhostSnifferParser.parse(json, SocialPlatform.XHS, page))
        assertEquals("标题", parsed.title)
        assertNull(parsed.videoStreamUrl)
        assertEquals(listOf("https://img.xhscdn.com/n/1.jpg"), parsed.imageUrls)
    }

    @Test fun identifiesLoginWallWithoutTreatingItAsAuthoredText() {
        for (keyword in listOf("登录后查看", "验证码", "滑动拼图")) {
            val json = """{"title":"小红书","description":"平台默认文案","wallText":"请完成$keyword"}"""
            val page = "https://www.xiaohongshu.com/explore/id"
            val result = requireNotNull(GhostSnifferParser.parse(json, SocialPlatform.XHS, page))
            assertTrue(result.hitLoginWall)
            assertEquals("", result.description)
            val withBody = json.replace("\"wallText\"", "\"body\":\"笔记作者正文\",\"wallText\"")
            assertEquals("笔记作者正文", GhostSnifferParser.parse(withBody, SocialPlatform.XHS, page)?.description)
        }
    }
}
