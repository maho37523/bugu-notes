package com.dspro.android.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamUrlClassifierTest {
    @Test fun identifiesPlatformStreamsAndDashTrackTypes() {
        val classify = StreamUrlClassifier::classify
        assertEquals(StreamKind.VIDEO, classify("https://v3.douyinvod.com/abc/file.mp4?token=123", null, null))
        assertEquals(StreamKind.VIDEO, classify("https://v3.douyinvod.com/abc/chunk", "video/mp4", 20_000))
        assertEquals(StreamKind.VIDEO, classify("https://cn.bilivideo.com/upgcxcode/97/388-30080.m4s", null, null))
        assertEquals(StreamKind.AUDIO, classify("https://cn.bilivideo.com/upgcxcode/97/388-30280.m4s", "application/octet-stream", 80_000))
        assertEquals(StreamKind.AUDIO, classify("https://sns-video.xhscdn.com/stream/notes/42", "audio/mp4", 20_000))
        assertEquals(StreamKind.VIDEO, classify("https://sns-video.xhscdn.com/stream/notes/42", "video/mp4; charset=utf-8", 10_240))
        assertEquals(StreamKind.AUDIO, classify("https://cdn.example.org/session/audio.mp3", null, null))
    }

    @Test fun rejectsStaticFilesTrackersAndUndersizeProbes() {
        val urls = listOf("assets/player.js", "assets/site.css", "telemetry/audio.mp4", "ads/sample.mp4", "track.vtt", "cover.webp")
        urls.forEach { assertNull(StreamUrlClassifier.classify("https://v3.douyinvod.com/$it")) }
        assertNull(StreamUrlClassifier.classify("https://v3.douyinvod.com/video/42", "text/html", 36_000))
        assertNull(StreamUrlClassifier.classify("https://v3.douyinvod.com/42.mp4", "video/mp4", 10_239))
        assertNull(StreamUrlClassifier.classify("https://bilivideo.com.example.org/42/segment"))
    }

    @Test fun platformSeoCopyIsRemovedAndMultilinePostIsRetained() {
        assertTrue(StreamUrlClassifier.isSeoPlaceholder("抖音，记录美好生活。这里有更多视频"))
        assertTrue(StreamUrlClassifier.isSeoPlaceholder("小红书 - 你的生活指南"))
        assertTrue(StreamUrlClassifier.isSeoPlaceholder("哔哩哔哩是国内知名的视频弹幕网站"))
        assertFalse(StreamUrlClassifier.isSeoPlaceholder("如何在抖音记录咖啡配方"))
        val body = "步骤一\n" + "这是正文。".repeat(200)
        val raw = org.json.JSONObject().put("title", "小红书").put("body", body).toString()
        val result = requireNotNull(GhostSnifferParser.parse(raw, SocialPlatform.XHS, "https://www.xiaohongshu.com/explore/test"))
        assertEquals("", result.title)
        assertEquals(body, result.description)
    }
}
