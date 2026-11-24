package com.dspro.android.media

import com.dspro.android.network.SocialPlatform
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class XhsPostClassifierTest {
    @Test fun normalLivePhotoStreamIsNotVideo() {
        val note = JSONObject(
            """{"type":"normal","title":"实况","desc":"正文足够长可以整理",
            "imageList":[{"livePhoto":true,"stream":{"h264":[{"masterUrl":"https://sns-video.xhscdn.com/live.mp4"}]}}]}""",
        )
        assertFalse(XhsPostClassifier.isVideoPost(note, ""))
        assertTrue(XhsPostClassifier.extractVideoCandidates(note).isEmpty())
    }

    @Test fun emptyNoteTypeWithoutVideoSignalsNeedsForegroundOnSsr() {
        val note = JSONObject(
            """{"type":"","title":"封面","desc":"至少八个字以上的描述正文",
            "imageList":[{"urlDefault":"https://sns-img.xhscdn.com/cover.jpg"}]}""",
        )
        val resolved = XhsPostClassifier.resolveSsr(note, "", "封面", "至少八个字以上的描述正文",
            listOf("https://sns-img.xhscdn.com/cover.jpg")) { it }
        assertEquals(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, resolved.mediaType)
    }

    @Test fun normalTextPostPassesWithoutForeground() {
        val note = JSONObject("""{"type":"normal","title":"标题","desc":"纯文字笔记内容"}""")
        val resolved = XhsPostClassifier.resolveSsr(note, "", "标题", "纯文字笔记内容", emptyList()) { it }
        assertEquals(ResolvedMediaType.IMAGE_POST, resolved.mediaType)
        assertTrue(resolved.imageUrls.isEmpty())
        assertEquals("纯文字笔记内容", resolved.pageText)
    }

    @Test fun videoCandidatesPreferHttpsAndFilterNoise() {
        val note = JSONObject(
            """{"type":"video","video":{"media":{"stream":{"h264":[
            {"masterUrl":"http://sns-video.xhscdn.com/primary.mp4","backupUrls":["blob:local","https://sns-img.xhscdn.com/a.jpg"]},
            {"masterUrl":"https://sns-video.xhscdn.com/backup.mp4"}]}}},
            "consumer":{"originVideoKey":"stream/key.mp4"}}""",
        )
        val urls = XhsPostClassifier.extractVideoCandidates(note)
        assertEquals(
            listOf(
                "https://sns-video.xhscdn.com/primary.mp4",
                "http://sns-video.xhscdn.com/primary.mp4",
                "https://sns-video.xhscdn.com/backup.mp4",
                "https://sns-video-bd.xhscdn.com/stream/key.mp4",
            ),
            urls,
        )
    }

    @Test fun isXhsVideoUrlAcceptsHttpHttpsAndRejectsImages() {
        assertTrue(XhsPostClassifier.isXhsVideoUrl("http://sns-video-bd.xhscdn.com/stream/fixture.mp4"))
        assertTrue(XhsPostClassifier.isXhsVideoUrl("https://sns-bak-1251524319.xhscdn.com/clip.mp4"))
        assertTrue(XhsPostClassifier.isXhsVideoUrl("https://fe-video-qc.xhscdn.com/fe/stream"))
        assertFalse(XhsPostClassifier.isXhsVideoUrl("https://sns-webpic.xhscdn.com/cover"))
        assertFalse(XhsPostClassifier.isXhsVideoUrl("https://sns-img.xhscdn.com/pic.webp"))
        assertFalse(XhsPostClassifier.isXhsVideoUrl("https://sns-video.xhscdn.com/track.m3u8"))
    }

    @Test fun findMobileNoteDataBeforeDesktopMap() {
        val root = JSONObject(
            """{"noteData":{"data":{"noteData":{"noteId":"m1","type":"normal",
            "imageList":[{"url":"https://sns-img.xhscdn.com/a.jpg"}]}}},
            "note":{"noteDetailMap":{"m1":{"note":{"noteId":"m1","type":"video","video":{}}}}}}""",
        )
        val note = requireNotNull(XhsPostClassifier.findXhsNote(root, "m1"))
        assertEquals("normal", note.optString("type"))
        val urls = XhsPostClassifier.extractPostImageUrls(note).toList()
        assertEquals(listOf("https://sns-img.xhscdn.com/a.jpg"), urls)
    }

    @Test fun extractPostImageUrlsUsesInfoListAndMobileKeys() {
        val note = JSONObject(
            """{"imageList":[{"urlPre":"https://sns-img.xhscdn.com/pre.jpg",
            "infoList":[{"urlDefault":"https://sns-img.xhscdn.com/from-info.jpg"}]}]}""",
        )
        assertEquals(
            listOf("https://sns-img.xhscdn.com/pre.jpg", "https://sns-img.xhscdn.com/from-info.jpg"),
            XhsPostClassifier.extractPostImageUrls(note).toList(),
        )
    }

    @Test fun capturedHttpXhsVideoMayAttachCookie() {
        val stream = PlatformMediaResolver.capturedMedia(
            SocialPlatform.XHS,
            "http://sns-video.xhscdn.com/primary.mp4",
            "web_session=fixture",
            pageUrl = "https://www.xiaohongshu.com/explore/id",
        )
        assertEquals("web_session=fixture", stream?.headers?.get("Cookie"))
        assertEquals(PlatformMediaResolver.DESKTOP_CHROME_UA, stream?.headers?.get("User-Agent"))
    }
}