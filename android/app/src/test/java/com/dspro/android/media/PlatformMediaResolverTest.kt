package com.dspro.android.media

import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.hasLoginCookie
import com.dspro.android.network.platformCookies
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

class PlatformMediaResolverTest {
    private val bvid = "BV1xx411c7mD"
    private val nav = """{"code":0,"data":{"wbi_img":{"img_url":"$WBI_IMG_FIXTURE","sub_url":"$WBI_SUB_FIXTURE"}}}"""

    @Test fun bilibiliShortAndLongUrlsUseCorrectPartAndScopedCookie() = runBlocking {
        val requests = mutableListOf<Response>()
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            when (url.path) {
                "/short" -> Response(url, status = 302, location = "https://www.bilibili.com/video/$bvid?p=2")
                "/x/web-interface/view" -> {
                    assertEquals("bvid=$bvid", url.query)
                    Response(url, """{"code":0,"data":{"cid":13,"title":"课程","desc":"原文","pages":[{"page":1,"cid":13},{"page":2,"cid":42}]}}""")
                }
                "/x/web-interface/nav" -> Response(url, nav)
                "/x/player/wbi/v2" -> {
                    assertEquals(BilibiliWbiSigner(WBI_IMG_FIXTURE, WBI_SUB_FIXTURE)
                        .query(mapOf("bvid" to bvid, "cid" to "42"), 1702204169), url.query)
                    Response(url, """{"code":0,"data":{"subtitle":{"subtitles":[
                        {"subtitle_url":"//aisubtitle.hdslb.com/bad"},{"subtitle_url":"//aisubtitle.hdslb.com/good"}]}}}""")
                }
                "/bad" -> Response(url, "invalid")
                "/good" -> Response(url, """{"body":[{"from":0,"content":"张三提出"},{"from":2,"content":"总量为 42 千克。"}]}""")
                else -> error("unexpected request")
            }.also(requests::add)
        }), cookieFor = {
            when (it) {
                "https://www.bilibili.com/" -> "buvid3=desktop"
                "https://bilibili.com/" -> "SESSDATA=fixture; buvid3=root"
                else -> error("unexpected cookie domain")
            }
        }, epochSeconds = { 1702204169 })

        for (address in listOf("https://b23.tv/short", "https://www.bilibili.com/video/$bvid?p=2")) {
            val result = requireNotNull(resolver.resolve(address))
            assertEquals(ResolvedMediaType.VIDEO, result.mediaType)
            assertEquals("原文", result.pageText)
            assertEquals("[00:00] 张三提出\n[00:02] 总量为 42 千克。", result.softSubtitle)
            assertNull(result.video)
        }
        assertEquals(bvid, PlatformMediaResolver.bilibiliVideoId(URI("https://www.bilibili.com/video/$bvid/")))
        assertNull(PlatformMediaResolver.bilibiliVideoId(URI("https://example.org/video/$bvid")))
        val player = requests.first { it.url.path == "/x/player/wbi/v2" }
        assertEquals("buvid3=desktop; SESSDATA=fixture", player.getRequestProperty("Cookie"))
        assertEquals("https://www.bilibili.com/", player.getRequestProperty("Referer"))
        assertFalse(player.getRequestProperty("User-Agent").contains("Mobile"))
        assertTrue(requests.filter { it.url.host != "api.bilibili.com" }.none { it.getRequestProperty("Cookie") != null })
    }

    @Test fun bilibiliRequestsSigned360pAndReportsHttpCodeOrEmptyDurl() = runBlocking {
        var playbackStatus = 200
        var payload = """{"code":0,"data":{"quality":16,"format":"mp4","durl":[{"url":"//fixture.bilivideo.com/file.mp4"}]}}"""
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            when (url.path) {
                "/x/web-interface/view" -> Response(url, """{"code":0,"data":{"cid":42,"title":"课程"}}""")
                "/x/web-interface/nav" -> Response(url, nav.replace("\"code\":0", "\"code\":-101"))
                "/x/player/wbi/v2" -> Response(url, """{"code":-101}""")
                "/x/player/wbi/playurl" -> {
                    assertEquals(BilibiliWbiSigner(WBI_IMG_FIXTURE, WBI_SUB_FIXTURE).query(
                        mapOf("avid" to "55", "cid" to "42", "fnval" to "1", "qn" to "16"), 1702204169), url.query)
                    Response(url, payload, playbackStatus)
                }
                else -> error("unexpected request")
            }
        }), cookieFor = { "SESSDATA=; buvid3=guest" }, epochSeconds = { 1702204169 })
        val page = "https://www.bilibili.com/video/av55"
        val stream = requireNotNull(resolver.resolve(page)?.video)
        assertEquals("https://fixture.bilivideo.com/file.mp4", stream.url)
        assertNull(stream.headers["Cookie"])

        playbackStatus = 403
        val denied = resolver.resolve(page)?.failure
        assertEquals(MediaResolveError.PLAYURL, denied?.code)
        assertTrue(denied?.message.orEmpty().contains("code=HTTP 403"))
        playbackStatus = 200
        payload = """{"code":0,"data":{"quality":16,"format":"mp4","durl":[]}}"""
        assertTrue(resolver.resolve(page)?.failure?.message.orEmpty().contains("durl"))
    }

    @Test fun xhslinkCnShortLinkResolvesLikeCom() = runBlocking {
        val route = "https://www.xiaohongshu.com/explore/cnfixture"
        val html = xhsHtml("normal", """"imageList":[{"urlDefault":"https://sns-img.xhscdn.com/1.jpg"}]""")
            .replace("fixture", "cnfixture")
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            if (url.host == "xhslink.cn") Response(url, status = 302, location = route) else Response(url, html)
        }))
        val result = requireNotNull(resolver.resolve("http://xhslink.cn/o/cnfixture"))
        assertEquals(ResolvedMediaType.IMAGE_POST, result.mediaType)
        assertEquals(listOf("https://sns-img.xhscdn.com/1.jpg"), result.imageUrls)
    }

    @Test fun xhsLoginRedirectWithoutNoteIdNeedsForeground() = runBlocking {
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            if (url.host.endsWith("xhslink.cn")) {
                Response(url, status = 302, location = "https://www.xiaohongshu.com/login?redirect=%2Fexplore")
            } else {
                Response(url, """<html><script>window.__INITIAL_STATE__={"note":{"noteDetailMap":{"feed":{"note":{"type":"normal","title":"推荐","imageList":[]}}}}}</script></html>""")
            }
        }))
        val result = requireNotNull(resolver.resolve("https://xhslink.cn/o/nologin"))
        assertEquals(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, result.mediaType)
        assertNull(result.video)
    }

    @Test fun xiaohongshuPreservesShareTokenAndCleansUndefinedOutsideStringLiterals() = runBlocking {
        val route = "https://www.xiaohongshu.com/discovery/item/fixture?xsec_token=synthetic%2Btoken&xsec_source=app_share"
        val requests = mutableListOf<Response>()
        val html = xhsHtml("video", """
            "video":{"media":{"stream":{"h264":[{"masterUrl":undefined,"backupUrls":["https://sns-video.xhscdn.com/fixture.mp4"]}]}}}
        """.trimIndent())
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            (if (url.host == "xhslink.com") Response(url, status = 302, location = route) else {
                assertEquals(route, url.toExternalForm())
                Response(url, html)
            }).also(requests::add)
        }), cookieFor = { if (it == route) "web_session=fixture; a1=token; webId=id; pathScoped=1" else null })
        val result = requireNotNull(resolver.resolve("https://xhslink.com/a/fixture"))
        assertEquals(ResolvedMediaType.VIDEO, result.mediaType)
        assertEquals("https://sns-video.xhscdn.com/fixture.mp4", result.video?.url)
        assertEquals("保留 :undefined 和 [undefined", result.pageText)
        assertNull(requests.first().getRequestProperty("Cookie"))
        assertEquals("web_session=fixture; a1=token; webId=id; pathScoped=1", requests.last().getRequestProperty("Cookie"))
        assertEquals(PlatformMediaResolver.MOBILE_SAFARI_UA, requests.last().getRequestProperty("User-Agent"))
        assertEquals(PlatformMediaResolver.MOBILE_SAFARI_UA, result.video?.headers?.get("User-Agent"))
        assertNull(result.video?.headers?.get("Cookie"))

        val images = (1..8).joinToString(",") { """{"urlDefault":"https://sns-img.xhscdn.com/$it.jpg","urlPre":"https://sns-img.xhscdn.com/preview.jpg"}""" }
        val post = PlatformMediaResolver.parseXiaohongshu(xhsHtml("normal", """"imageList":[$images]"""), "fixture")
        assertEquals(ResolvedMediaType.IMAGE_POST, post.mediaType)
        assertEquals((1..8).map { "https://sns-img.xhscdn.com/$it.jpg" }, post.imageUrls)
        assertNull(post.video)
    }

    @Test fun douyinModalIdRedirectResolvesSharePage() = runBlocking {
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            when (url.host) {
                "v.douyin.com" -> Response(url, status = 302, location = "https://www.douyin.com/discover?modal_id=42&modeFrom=")
                "www.iesdouyin.com" -> {
                    assertEquals("/share/video/42/", url.path)
                    Response(url, "<script>window._ROUTER_DATA = $DOUYIN_JSON;</script>")
                }
                "aweme.snssdk.com" -> Response(url, status = 307, location = "https://v.douyinvod.com/fixture.mp4")
                "v.douyinvod.com" -> Response(url, status = 206)
                else -> error("unexpected request ${url.host}")
            }
        }))
        val result = requireNotNull(resolver.resolve("https://v.douyin.com/modal"))
        assertEquals(ResolvedMediaType.VIDEO, result.mediaType)
        assertEquals("https://v.douyinvod.com/fixture.mp4", result.video?.url)
    }

    @Test fun douyinPlayAddrUriBuildsStreamAndItemInfoFallback() = runBlocking {
        val uriOnly = """{"loaderData":{"video_(id)/page":{"videoInfoRes":{"item_list":[{"aweme_id":"42",
            "desc":"uri作品","video":{"play_addr":{"uri":"fixture-uri"}}}]}}}}"""
        val parsed = PlatformMediaResolver.parseDouyin("<script>window._ROUTER_DATA = $uriOnly;</script>", true, "42")
        assertEquals(
            "https://aweme.snssdk.com/aweme/v1/play/?video_id=fixture-uri&ratio=1080p&line=0",
            parsed.video?.url,
        )
        val apiItem = """{"item_list":[{"aweme_id":"99","desc":"api作品",
            "video":{"play_addr":{"url_list":["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=api"]}}}]}"""
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            when (url.path) {
                "/share/video/99/" -> Response(url, "<html>无内嵌数据</html>")
                "/web/api/v2/aweme/iteminfo/" -> Response(url, apiItem)
                "/aweme/v1/play/" -> Response(url, status = 307, location = "https://v.douyinvod.com/api.mp4")
                else -> if (url.host == "v.douyinvod.com") Response(url, status = 206) else error(url.toString())
            }
        }))
        val resolved = requireNotNull(resolver.resolve("https://www.douyin.com/video/99"))
        assertEquals("https://v.douyinvod.com/api.mp4", resolved.video?.url)
    }

    @Test fun douyinMobileRouterUsesPlayAndResolvesFinalCdnWithoutForwardingCookie() = runBlocking {
        val requests = mutableListOf<Response>()
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            when (url.host) {
                "v.douyin.com" -> Response(url, status = 302, location = "https://www.douyin.com/video/42")
                "www.iesdouyin.com" -> {
                    assertEquals("/share/video/42/", url.path)
                    Response(url, "<script>window._ROUTER_DATA = $DOUYIN_JSON;</script>")
                }
                "aweme.snssdk.com" -> {
                    assertEquals("/aweme/v1/play/", url.path)
                    Response(url, status = 307, location = "https://v.douyinvod.com/fixture.mp4")
                }
                "v.douyinvod.com" -> Response(url, status = 206)
                else -> error("unexpected request")
            }.also(requests::add)
        }), cookieFor = { if (it.contains("douyin.com/")) "sessionid=fixture" else null })
        val result = requireNotNull(resolver.resolve("https://v.douyin.com/fixture"))
        assertEquals(ResolvedMediaType.VIDEO, result.mediaType)
        assertEquals("https://v.douyinvod.com/fixture.mp4", result.video?.url)
        assertTrue(requests.all { it.getRequestProperty("User-Agent") == PlatformMediaResolver.MOBILE_SAFARI_UA })
        assertEquals("bytes=0-0", requests.last().getRequestProperty("Range"))
        assertTrue(requests.take(2).all { it.getRequestProperty("Cookie") == "sessionid=fixture" })
        assertTrue(requests.drop(2).none { it.getRequestProperty("Cookie") != null })
        assertEquals(
            PlatformMediaResolver.platformHeaders(SocialPlatform.DOUYIN, PlatformMediaResolver.MOBILE_SAFARI_UA),
            result.video?.headers,
        )
    }

    @Test fun douyinPlayProbeFollowsDouyinCdnRedirectAndRetriesCandidate() = runBlocking {
        val requests = mutableListOf<Response>()
        val playRedirects = listOf(
            "https://v5-cold.douyincdn.com/aweme/unreachable.mp4",
            "https://v3-byte.bytevcloud.com/aweme/backup.mp4",
        )
        var playIdx = 0
        val json = """{"loaderData":{"video_(id)/page":{"videoInfoRes":{"item_list":[{"aweme_id":"88",
            "desc":"多候选","video":{"play_addr":{"url_list":[
            "https://aweme.snssdk.com/aweme/v1/play/?video_id=primary",
            "https://www.iesdouyin.com/aweme/v1/play/?video_id=secondary"]}}}]}}}}"""
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            when (url.host) {
                "www.iesdouyin.com" -> when {
                    url.path.contains("/aweme/v1/play") ->
                        Response(url, status = 307, location = playRedirects[playIdx++])
                    else -> Response(url, "<script>window._ROUTER_DATA = $json;</script>")
                }
                "aweme.snssdk.com" -> Response(url, status = 307, location = playRedirects[playIdx++])
                "v5-cold.douyincdn.com" -> Response(url, status = 403)
                "v3-byte.bytevcloud.com" -> Response(url, status = 206)
                else -> error("unexpected request ${url.host}")
            }.also(requests::add)
        }))
        val result = requireNotNull(resolver.resolve("https://www.douyin.com/video/88"))
        assertEquals("https://v3-byte.bytevcloud.com/aweme/backup.mp4", result.video?.url)
        assertEquals(1, result.fallbackVideos.size)
        assertTrue(requests.any { it.url.host == "v5-cold.douyincdn.com" })
        assertTrue(requests.any { it.url.host == "v3-byte.bytevcloud.com" })
    }

    @Test fun douyinFallsBackToPercentEncodedRenderDataAndRecognizesSlides() {
        val json = """{"app":{"videoDetail":{"awemeId":"42","desc":"照片文字","images":[{"url_list":["https://pic.douyinpic.com/fixture.jpg"]}]}}}"""
        val html = """<script type="application/json" id='RENDER_DATA'>${URLEncoder.encode(json, "UTF-8")}</script>"""
        val post = PlatformMediaResolver.parseDouyin(html, videoPage = false, id = "42")
        assertEquals(ResolvedMediaType.IMAGE_POST, post.mediaType)
        assertEquals(listOf("https://pic.douyinpic.com/fixture.jpg"), post.imageUrls)
        assertEquals("照片文字", post.pageText)
    }

    @Test fun redirectClientAllowsEightHopsAndDoesNotLeakCookiesAcrossProtocolOrSite() = runBlocking {
        val requests = mutableListOf<Response>()
        val headers = mapOf("Cookie" to "sessionid=fixture", "Referer" to "https://start.example/", "User-Agent" to "fixture-UA")
        val http = HttpRedirectClient({}, { url ->
            val step = url.path.substringAfterLast('/').toInt()
            val next = when (step) {
                0 -> "http://start.example/1"
                1 -> "https://cdn.example/2"
                else -> "/${step + 1}"
            }
            Response(url, "ok", if (step >= 8) 200 else listOf(301, 302, 303, 307, 308)[step % 5], next)
                .also(requests::add)
        })
        val result = http.read(URI("https://start.example/0"), headers, { true }, 100)
        assertEquals("https://cdn.example/8", result.uri.toString())
        assertEquals("ok", result.body)
        assertEquals(9, requests.size)
        assertEquals("sessionid=fixture", requests.first().getRequestProperty("Cookie"))
        assertTrue(requests.drop(1).none { it.getRequestProperty("Cookie") != null })
        assertTrue(requests.all { it.disconnected && !it.instanceFollowRedirects && it.connectTimeout == 20_000 &&
            it.readTimeout == 120_000 && it.getRequestProperty("Referer") == headers["Referer"] &&
            it.getRequestProperty("User-Agent") == headers["User-Agent"] })

        val loop = HttpRedirectClient({}, { Response(it, status = 302, location = "/0") })
        assertTrue(runCatching { loop.read(URI("https://start.example/0"), headers, { true }, 100) }
            .exceptionOrNull()?.message.orEmpty().contains("8"))
        val cancelled = PlatformMediaResolver(HttpRedirectClient({ throw CancellationException() }))
        assertTrue(runCatching { cancelled.resolve("https://b23.tv/short") }.exceptionOrNull() is CancellationException)
    }

    @Test fun platformWebSessionCookies() {
        fun loggedIn(platform: SocialPlatform, header: String) = platform.hasLoginCookie(platformCookies(platform) { header })
        assertFalse(loggedIn(SocialPlatform.BILIBILI, "SESSDATA=; buvid3=guest"))
        assertTrue(loggedIn(SocialPlatform.BILIBILI, "SESSDATA=fixture"))
        assertTrue(loggedIn(SocialPlatform.BILIBILI, "DedeUserID=42; buvid3=guest"))
        assertFalse(loggedIn(SocialPlatform.DOUYIN, "passport_csrf_token=fixture; ttwid=guest"))
        assertTrue(loggedIn(SocialPlatform.DOUYIN, "sessionid_ss=fixture"))
        assertTrue(loggedIn(SocialPlatform.DOUYIN, "s_v_web_id=fixture"))
        assertTrue(loggedIn(SocialPlatform.XHS, "web_session=fixture"))
        assertFalse(loggedIn(SocialPlatform.XHS, "a1=token; webId=id"))
        assertFalse(platformCookies(SocialPlatform.XHS) { "" }.isNotEmpty())
    }

    @Test fun fastPathUsesShortTimeoutsAndUnreachableNetworkFailsFast() = runBlocking {
        val requests = mutableListOf<Response>()
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            when (url.host) {
                "v.douyin.com" -> Response(url, status = 302, location = "https://www.douyin.com/video/42")
                "www.iesdouyin.com" -> Response(url, "<script>window._ROUTER_DATA = $DOUYIN_JSON;</script>")
                "aweme.snssdk.com" -> Response(url, status = 307, location = "https://v.douyinvod.com/fixture.mp4")
                "v.douyinvod.com" -> Response(url, status = 206)
                else -> error("unexpected request")
            }.also(requests::add)
        }), cookieFor = { if (it.contains("douyin.com/")) "sessionid=fixture" else null })
        requireNotNull(resolver.resolve("https://v.douyin.com/fixture"))
        assertTrue(requests.all {
            it.connectTimeout == PlatformMediaResolver.FAST_CONNECT_TIMEOUT_MS &&
                it.readTimeout in setOf(
                    PlatformMediaResolver.FAST_HTML_READ_TIMEOUT_MS,
                    PlatformMediaResolver.FAST_CDN_READ_TIMEOUT_MS,
                )
        })

        val offline = PlatformMediaResolver(HttpRedirectClient({ throw UnknownHostException("offline") }))
        val broken = requireNotNull(offline.resolve("https://v.douyin.com/offline"))
        assertEquals(ResolvedMediaType.UNKNOWN, broken.mediaType)
        assertTrue(broken.failure?.message.orEmpty().contains("域名不可达"))
    }

    @Test fun xhsMobileH5VideoPostUsesSafariUaAndFullCandidateQueue() = runBlocking {
        val route = "https://www.xiaohongshu.com/discovery/item/mobvid"
        val html = xhsMobileHtml(
            "mobvid",
            "video",
            """
            "video":{"media":{"stream":{"h264":[{"masterUrl":"https://sns-video.xhscdn.com/h264.mp4"}],
            "h265":[{"masterUrl":"https://sns-video.xhscdn.com/h265.mp4"}]}}},
            "consumer":{"originVideoKey":"stream/key.mp4"}
            """.trimIndent(),
        )
        val requests = mutableListOf<Response>()
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            (if (url.host == "xhslink.cn") Response(url, status = 302, location = route) else Response(url, html))
                .also(requests::add)
        }))
        val result = requireNotNull(resolver.resolve("https://xhslink.cn/o/mobvid"))
        assertEquals(ResolvedMediaType.VIDEO, result.mediaType)
        assertEquals("https://sns-video.xhscdn.com/h264.mp4", result.video?.url)
        assertEquals(2, result.fallbackVideos.size)
        assertEquals(PlatformMediaResolver.MOBILE_SAFARI_UA, requests.last().getRequestProperty("User-Agent"))
        assertEquals(PlatformMediaResolver.MOBILE_SAFARI_UA, result.video?.headers?.get("User-Agent"))
    }

    @Test fun xhsMobileH5ImageLivePhotoAndTextPosts() {
        val image = xhsMobileHtml("mobimg", "normal", """
            "imageList":[{"url":"//sns-img.xhscdn.com/1.jpg","urlPre":"https://sns-img.xhscdn.com/pre.jpg"}]
        """.trimIndent())
        val live = xhsMobileHtml("moblive", "normal", """
            "imageList":[{"urlDefault":"https://sns-img.xhscdn.com/live.jpg",
            "livePhoto":true,"stream":{"h264":[{"masterUrl":"https://sns-video.xhscdn.com/live.mp4"}]}}]
        """.trimIndent())
        val textOnly = xhsMobileHtml("mobtxt", "normal", """"imageList":[]""".trimIndent())
        assertEquals(
            ResolvedMediaType.IMAGE_POST,
            PlatformMediaResolver.parseXiaohongshu(image, "mobimg").mediaType,
        )
        assertEquals(
            listOf("https://sns-img.xhscdn.com/pre.jpg", "https://sns-img.xhscdn.com/1.jpg"),
            PlatformMediaResolver.parseXiaohongshu(image, "mobimg").imageUrls,
        )
        val liveResult = PlatformMediaResolver.parseXiaohongshu(live, "moblive")
        assertEquals(ResolvedMediaType.IMAGE_POST, liveResult.mediaType)
        assertNull(liveResult.video)
        val textResult = PlatformMediaResolver.parseXiaohongshu(textOnly, "mobtxt")
        assertEquals(ResolvedMediaType.IMAGE_POST, textResult.mediaType)
        assertTrue(textResult.imageUrls.isEmpty())
        assertTrue(textResult.pageText.length >= 8)
    }

    @Test fun xhsMobileForegroundFallsBackToDesktopWithCookie() = runBlocking {
        val route = "https://www.xiaohongshu.com/explore/deskbk"
        val mobileMissing = """<script>window.__INITIAL_STATE__={"noteData":{"data":{"widgets":[]}}};</script>"""
        val desktop = xhsHtml("normal", """"imageList":[{"urlDefault":"https://sns-img.xhscdn.com/desk.jpg"}]""")
            .replace("fixture", "deskbk")
        val requests = mutableListOf<Response>()
        var pageLoads = 0
        val resolver = PlatformMediaResolver(HttpRedirectClient({}, { url ->
            val body = if (url.host == "xhslink.com") {
                Response(url, status = 302, location = route)
            } else {
                pageLoads++
                Response(url, if (pageLoads == 1) mobileMissing else desktop)
            }
            body.also(requests::add)
        }), cookieFor = { "web_session=fixture" })
        val result = requireNotNull(resolver.resolve("https://xhslink.com/a/deskbk"))
        assertEquals(ResolvedMediaType.IMAGE_POST, result.mediaType)
        assertEquals(listOf("https://sns-img.xhscdn.com/desk.jpg"), result.imageUrls)
        assertTrue(requests.any { it.getRequestProperty("User-Agent")?.contains("Mobile") == true })
        assertTrue(requests.any { it.getRequestProperty("User-Agent") == PlatformMediaResolver.DESKTOP_CHROME_UA })
    }

    @Test fun xiaohongshuStreamCodecPriorityAndVideoWithoutUrlNeedsForeground() {
        val h264First = xhsHtml("video", """
            "video":{"media":{"stream":{"h264":[{"masterUrl":"https://sns-video.xhscdn.com/h264.mp4"}],
            "h265":[{"masterUrl":"https://sns-video.xhscdn.com/h265.mp4"}]}}},
            "consumer":{"originVideoKey":"stream/key.mp4"}
        """.trimIndent())
        assertEquals(
            "https://sns-video.xhscdn.com/h264.mp4",
            PlatformMediaResolver.parseXiaohongshu(h264First, "fixture").video?.url,
        )
        val originBeforeH265 = xhsHtml("video", """
            "video":{"media":{"stream":{"h265":[{"masterUrl":"https://sns-video.xhscdn.com/h265-only.mp4"}]}}},
            "consumer":{"originVideoKey":"stream/preferred.mp4"}
        """.trimIndent())
        assertEquals(
            "https://sns-video-bd.xhscdn.com/stream/preferred.mp4",
            PlatformMediaResolver.parseXiaohongshu(originBeforeH265, "fixture").video?.url,
        )
        val backup = xhsHtml("video", """
            "video":{"media":{"stream":{"h264":[{"backupUrls":["https://sns-video.xhscdn.com/backup.mp4"]}]}}}
        """.trimIndent())
        assertEquals(
            "https://sns-video.xhscdn.com/backup.mp4",
            PlatformMediaResolver.parseXiaohongshu(backup, "fixture").video?.url,
        )
        val videoOnly = xhsHtml("video", """"imageList":[{"urlDefault":"https://sns-img.xhscdn.com/cover.jpg"}]""")
        assertEquals(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, PlatformMediaResolver.parseXiaohongshu(videoOnly, "fixture").mediaType)
    }

    @Test fun xiaohongshuPrefersOriginKeyAndScopesSearchToTheSharedNote() {
        val html = xhsHtml("video", """
            "video":{"media":{"stream":[{"masterUrl":"https://sns-video.xhscdn.com/fallback.mp4"}]},
            "more":[[{"consumer":{"originVideoKey":"stream/fixture.mp4"}}]]}
        """.trimIndent())
        val result = PlatformMediaResolver.parseXiaohongshu(html, "fixture")
        assertEquals("https://sns-video-bd.xhscdn.com/stream/fixture.mp4", result.video?.url)
        assertEquals(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, PlatformMediaResolver.parseXiaohongshu(html, "other").mediaType)
    }

    @Test fun absentVideoAndChallengeResponsesRequireForegroundExtraction() = runBlocking {
        val xhsWithCover = xhsHtml("normal", """"imageList":[{"urlDefault":"https://sns-img.xhscdn.com/cover.jpg"}]""")
        val xhsVideo = """<meta content="video.other" property="og:type">$xhsWithCover"""
        val dyVideo = DOUYIN_JSON.replace("https://aweme.snssdk.com/aweme/v1/playwm/?video_id=fixture", "blob:fixture")
        val normalWithOgVideo = PlatformMediaResolver.parseXiaohongshu(xhsVideo, "fixture")
        assertEquals(ResolvedMediaType.IMAGE_POST, normalWithOgVideo.mediaType)
        assertEquals(listOf("https://sns-img.xhscdn.com/cover.jpg"), normalWithOgVideo.imageUrls)
        val cases = listOf(
            PlatformMediaResolver.parseXiaohongshu("<html>请完成验证</html>", "fixture"),
            PlatformMediaResolver.parseDouyin("<script>document.cookie='__ac_nonce=fixture'</script>", true, "42"),
            PlatformMediaResolver.parseDouyin("<script>window._ROUTER_DATA = $dyVideo;</script>", true, "42"),
            PlatformMediaResolver(HttpRedirectClient({}, { Response(it, status = 403) }))
                .resolve("https://www.xiaohongshu.com/explore/fixture"),
        )
        for (result in cases) {
            assertEquals(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, result?.mediaType)
            assertNull(result?.video)
            assertTrue(result?.imageUrls.orEmpty().isEmpty())
        }
    }

    @Test fun foregroundCaptureRejectsImagesBlobsAndUnrelatedHosts() {
        val platform = SocialPlatform.DOUYIN
        val page = "https://www.douyin.com/video/42"
        val snapshot = """{"state":$DOUYIN_JSON,"src":"blob:fixture"}"""
        assertEquals("https://aweme.snssdk.com/aweme/v1/play/?video_id=fixture",
            PlatformMediaResolver.pageVideoUrl(platform, page, snapshot))
        assertNull(PlatformMediaResolver.pageVideoUrl(platform, page.replace("42", "123"), snapshot))
        assertNull(PlatformMediaResolver.networkVideoUrl(platform, "https://douyinvod.com.fixture.invalid/foreign.mp4"))
        assertNull(PlatformMediaResolver.networkVideoUrl(platform, "blob:https://www.douyin.com/temporary"))
        assertNull(PlatformMediaResolver.networkVideoUrl(SocialPlatform.XHS, "https://sns-img.xhscdn.com/cover.jpg"))
        assertNull(PlatformMediaResolver.networkVideoUrl(SocialPlatform.XHS, "https://sns-webpic.xhscdn.com/2024/cover.avif"))
        assertEquals(
            "https://sns-video-bd.xhscdn.com/spectrum/stream",
            PlatformMediaResolver.networkVideoUrl(SocialPlatform.XHS, "https://sns-video-bd.xhscdn.com/spectrum/stream"),
        )
        assertEquals(
            "http://sns-video.xhscdn.com/primary.mp4",
            PlatformMediaResolver.networkVideoUrl(SocialPlatform.XHS, "http://sns-video.xhscdn.com/primary.mp4"),
        )
        assertEquals("https://v.douyinvod.com/real.mp4", PlatformMediaResolver.networkVideoUrl(platform, "https://v.douyinvod.com/real.mp4"))
        assertEquals(
            "https://v.zjcdn.com/synthetic.mp4",
            PlatformMediaResolver.networkVideoUrl(platform, "https://v.zjcdn.com/synthetic.mp4"),
        )
        assertEquals(
            "https://api.snssdk.com/aweme/v1/play/?video_id=fixture",
            PlatformMediaResolver.networkVideoUrl(platform, "https://api.snssdk.com/aweme/v1/play/?video_id=fixture"),
        )
    }

    @Test fun snapshotChallengeAndScopedCaptureHeaders() {
        assertTrue(PlatformMediaResolver.snapshotHitPlatformChallenge("请拖动滑块并完成安全验证"))
        assertFalse(PlatformMediaResolver.snapshotHitPlatformChallenge("正常作品简介"))
        val foreign = PlatformMediaResolver.capturedMedia(
            SocialPlatform.DOUYIN, "https://evil.example/clip.mp4", "sessionid=fixture", captureHeaders = emptyMap(),
        )
        assertNull(foreign)
        val trusted = PlatformMediaResolver.capturedMedia(
            SocialPlatform.DOUYIN,
            "https://v.douyinvod.com/real.mp4",
            "sessionid=fixture",
            captureHeaders = mapOf("Referer" to "https://www.douyin.com/video/42"),
        )
        assertEquals("sessionid=fixture", trusted?.headers?.get("Cookie"))
    }

    private fun xhsHtml(type: String, media: String) = """
        <script>window.__INITIAL_STATE__ = {"unused":undefined,"list":[undefined, undefined],
        "note":{"noteDetailMap":{"fixture":{"note":{"noteId":"fixture","type":"$type",
        "title":"标题","desc":"保留 :undefined 和 [undefined",$media}}}}};</script>
    """.trimIndent()

    private fun xhsMobileHtml(noteId: String, type: String, media: String) = """
        <script>window.__INITIAL_STATE__ = {"noteData":{"data":{"noteData":{
        "noteId":"$noteId","type":"$type","title":"标题","desc":"至少八个字的正文描述",
        $media}}}};</script>
    """.trimIndent()

    private class Response(url: URL, private val body: String = "", private val status: Int = 200,
        private val location: String? = null) : HttpURLConnection(url) {
        var disconnected = false
        override fun connect() = Unit
        override fun disconnect() { disconnected = true }
        override fun usingProxy() = false
        override fun getResponseCode() = status
        override fun getHeaderField(name: String): String? = if (name == "Location") location else null
        override fun getInputStream() = body.byteInputStream()
    }

    companion object {
        private const val DOUYIN_JSON = """{"loaderData":{"video_(id)/page":{"videoInfoRes":{"item_list":[{"aweme_id":"42",
            "desc":"视频正文","video":{"bit_rate":[{"rendition":{"play_addr":{"url_list":["https://aweme.snssdk.com/aweme/v1/playwm/?video_id=fixture"]}}}]}}]}}}}"""
    }
}
