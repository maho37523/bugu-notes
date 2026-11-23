package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.hasLoginCookie
import com.dspro.android.network.hostWithin
import com.dspro.android.network.platformCookies
import com.dspro.android.network.webUri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.URI
import java.net.URLDecoder
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException

internal enum class ResolvedMediaType { VIDEO, IMAGE_POST, UNKNOWN, NEEDS_FOREGROUND_EXTRACT }

internal enum class MediaResolveError {
    SHARE_REDIRECT, VIEW, CID, WBI, PLAYURL, SSR_MISSING, SSR_INVALID, ACCESS_BLOCKED, VIDEO_URL, VIDEO_REDIRECT,
}

internal const val FOREGROUND_EXTRACT_HINT = "平台触发验证或视频地址缺失"

internal class DirectMediaPayload(
    val pageUrl: String,
    val videoUrl: String? = null,
    val cookie: String? = null,
    val captureHeaders: Map<String, String> = emptyMap(),
    val pageExtractJson: String? = null,
)

internal fun Map<String, String>.headersToWire(): String =
    entries.joinToString("\n") { (key, value) -> "$key\t$value" }

internal fun String.headersFromWire(): Map<String, String> = lineSequence()
    .mapNotNull { line ->
        val tab = line.indexOf('\t')
        if (tab <= 0) null else line.substring(0, tab) to line.substring(tab + 1)
    }.toMap()

internal data class MediaResolveFailure(val code: MediaResolveError, val message: String)

internal data class ResolvedMedia(
    val mediaType: ResolvedMediaType,
    val title: String = "",
    val pageText: String = "",
    val coverUrl: String? = null,
    val video: MediaSource? = null,
    val imageUrls: List<String> = emptyList(),
    val imageHeaders: Map<String, String> = emptyMap(),
    val softSubtitle: String? = null,
    val failure: MediaResolveFailure? = null,
    val audio: MediaSource? = null,
)

internal class PlatformMediaResolver(
    private val http: HttpRedirectClient = HttpRedirectClient(),
    private val cookieFor: (String) -> String? = { null },
    private val epochSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    suspend fun resolve(url: String): ResolvedMedia? {
        val uri = webUri(url) ?: return null
        return when {
            SocialPlatform.BILIBILI.acceptsPage(uri) -> bilibili(uri)
            SocialPlatform.XHS.acceptsPage(uri) -> xiaohongshu(uri)
            SocialPlatform.DOUYIN.acceptsPage(uri) -> douyin(uri)
            else -> null
        }
    }

    private suspend fun bilibili(uri: URI): ResolvedMedia {
        val platform = SocialPlatform.BILIBILI
        val cookies = platformCookies(platform, cookieFor)
        val needsLogin = !platform.hasLoginCookie(cookies)
        val headers = platformHeaders(platform, DESKTOP_CHROME_UA)
        val apiHeaders = headers.withCookies(cookies)
        val video = ResolvedMedia(ResolvedMediaType.VIDEO)
        val page = if (uri.hostWithin("b23.tv")) {
            attempt { http.read(uri, headers, platform::acceptsPage, 0, stopAt = { bilibiliVideoId(it) != null }) }?.uri
                ?: return video.fail(MediaResolveError.SHARE_REDIRECT, "B站短链跳转失败，请重试")
        } else uri
        val id = bilibiliVideoId(page) ?: return video.fail(MediaResolveError.SHARE_REDIRECT, "B站链接未解析到视频编号")
        val isBvid = id.startsWith("BV")
        val viewKey = if (isBvid) "bvid" else "aid"
        val value = if (isBvid) id else id.drop(2)

        suspend fun api(path: String): BiliResponse {
            val result = http.read(URI("https://api.bilibili.com$path"), apiHeaders,
                { it.host == "api.bilibili.com" && it.scheme == "https" }, JSON_LIMIT)
            val root = json(result.body)
            return BiliResponse(if (result.status == 200) root?.optInt("code", -1)?.toString() ?: "JSON异常"
                else "HTTP ${result.status}", root?.optJSONObject("data"))
        }

        val viewResponse = attempt { api("/x/web-interface/view?$viewKey=$value") }
        val view = viewResponse?.data?.takeIf { viewResponse.code == "0" }
            ?: return video.fail(MediaResolveError.VIEW, "B站视频详情读取失败(code=${viewResponse?.code ?: "网络异常"})")
        val anchored = video.copy(title = view.string("title"), pageText = view.string("desc"),
            coverUrl = mediaUrl(view.string("pic"), platform))
        val part = page.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("p=") }
            ?.substringAfter('=')?.toIntOrNull()?.takeIf { it > 0 } ?: 1
        val cid = view.optJSONArray("pages").objects().firstOrNull { it.optInt("page") == part }?.optLong("cid")
            ?: view.optLong("cid").takeIf { part == 1 } ?: 0
        if (cid <= 0) return anchored.fail(MediaResolveError.CID, "B站未找到第 ${part} P 的视频分段")
        val signer = attempt {
            val nav = api("/x/web-interface/nav")
            check(nav.code in setOf("0", "-101"))
            val keys = requireNotNull(nav.data?.optJSONObject("wbi_img"))
            BilibiliWbiSigner(keys.string("img_url"), keys.string("sub_url"))
        } ?: return anchored.fail(MediaResolveError.WBI, "B站 WBI 签名资料不可用")

        val signed = signer.query(mapOf(viewKey to value, "cid" to cid.toString()), epochSeconds())
        val tracks = attempt { api("/x/player/wbi/v2?$signed") }?.takeIf { it.code == "0" }
            ?.data?.optJSONObject("subtitle")?.optJSONArray("subtitles").objects()
        for (track in tracks.take(8)) {
            val address = mediaUrl(track.string("subtitle_url"), platform)?.let(::URI) ?: continue
            val text = attempt {
                val response = http.read(address, headers, platform::acceptsResource, SOFT_SUBTITLE_BYTES)
                SoftSubtitleFetcher.parseBilibiliCaptions(response.body.orEmpty(), timestamps = true,
                    duration = view.optLong("duration") * 1000)
            }
            if (!text.isNullOrBlank()) return anchored.copy(softSubtitle = text)
        }

        val query = signer.query(mapOf((if (isBvid) "bvid" else "avid") to value, "cid" to cid.toString(),
            "fnval" to "1", "qn" to "16"), epochSeconds())
        val playback = try {
            api("/x/player/wbi/playurl?$query")
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            BiliResponse(networkReason(error), null)
        }
        val data = playback.data?.takeIf { playback.code == "0" }
        val segment = data?.optJSONArray("durl").objects().firstOrNull()
        val stream = segment?.let { mediaUrl(it.string("url"), platform)
            ?: it.optJSONArray("backup_url").strings().firstNotNullOfOrNull { url -> mediaUrl(url, platform) } }
        val code = when {
            playback.code != "0" -> playback.code
            segment == null -> "0，durl 不可用"
            data?.optInt("quality")?.let { it != 0 && it != 16 } == true -> "0，非 360p"
            data?.string("format").orEmpty().let { it.isNotEmpty() && !it.startsWith("mp4") } -> "0，非 MP4"
            stream == null -> "0，MP4 地址缺失"
            else -> null
        }
        if (code != null) return anchored.fail(MediaResolveError.PLAYURL,
            "B站未命中字幕且360p拉流失败(code=$code)" + if (needsLogin) "，可登录后重试" else "")
        return anchored.copy(video = MediaSource(requireNotNull(stream), headers))
    }

    private suspend fun xiaohongshu(uri: URI): ResolvedMedia {
        val platform = SocialPlatform.XHS
        val headers = platformHeaders(platform, DESKTOP_CHROME_UA)
        val result = try {
            http.read(
                uri, headers, platform::acceptsPage, HTML_LIMIT,
                cookieAllowed = { it.hostWithin("xiaohongshu.com") },
                cookiesForHop = { cookieFor(it.toASCIIString()) },
                connectTimeoutMs = FAST_CONNECT_TIMEOUT_MS,
                readTimeoutMs = FAST_HTML_READ_TIMEOUT_MS,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            return if (isUnreachableNetwork(error)) {
                networkFailure("小红书分享页读取失败（${explicitNetworkMessage(error)}）")
            } else {
                needsForeground(MediaResolveError.SHARE_REDIRECT, "小红书分享页读取失败（${networkReason(error)}）")
            }
        }
        if (result.status !in 200..299) return when (result.status) {
            403, 412 -> needsForeground(MediaResolveError.ACCESS_BLOCKED,
                "小红书分享页访问失败（HTTP ${result.status}），可在前台完成验证后重试")
            else -> needsForeground(MediaResolveError.ACCESS_BLOCKED,
                "小红书分享页访问失败（HTTP ${result.status}），可登录后重试")
        }
        val id = xhsPath.find(result.uri.path.orEmpty())?.groupValues?.get(1)
            ?: return needsForeground(MediaResolveError.SHARE_REDIRECT, "小红书跳转后未找到笔记编号，可能触发风控")
        return parseXiaohongshu(result.body.orEmpty(), id).let { parsed ->
            parsed.copy(video = parsed.video?.let { capturedMedia(platform, it.url, mediaCookie(it.url)) },
                imageHeaders = headers)
        }
    }

    private suspend fun douyin(uri: URI): ResolvedMedia {
        val platform = SocialPlatform.DOUYIN
        val headers = platformHeaders(platform, MOBILE_SAFARI_UA)
        val landing = if (douyinPath.containsMatchIn(uri.path.orEmpty())) uri else {
            try {
                http.read(
                    uri, headers, platform::acceptsPage, 0,
                    stopAt = { douyinPath.containsMatchIn(it.path.orEmpty()) || douyinIdQuery.containsMatchIn(it.rawQuery.orEmpty()) },
                    cookieAllowed = platform::acceptsPage,
                    cookiesForHop = { cookieFor(it.toASCIIString()) },
                    connectTimeoutMs = FAST_CONNECT_TIMEOUT_MS,
                    readTimeoutMs = FAST_HTML_READ_TIMEOUT_MS,
                ).uri
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                return if (isUnreachableNetwork(error)) {
                    networkFailure("抖音短链跳转失败（${explicitNetworkMessage(error)}）")
                } else {
                    needsForeground(MediaResolveError.SHARE_REDIRECT, "抖音短链跳转失败（${networkReason(error)}）")
                }
            }
        }
        val match = douyinPath.find(landing.path.orEmpty())
        val id = match?.groupValues?.get(2) ?: douyinIdQuery.find(landing.rawQuery.orEmpty())?.groupValues?.get(1)
            ?: return needsForeground(MediaResolveError.SHARE_REDIRECT, "抖音分享链接未解析到作品编号")
        val kind = match?.groupValues?.get(1)?.let { if (it == "slides") "note" else it } ?: "video"
        val page = URI("https://www.iesdouyin.com/share/$kind/$id/")
        val response = try {
            http.read(
                page, headers, platform::acceptsPage, HTML_LIMIT,
                cookieAllowed = platform::acceptsPage,
                cookiesForHop = { cookieFor(it.toASCIIString()) },
                connectTimeoutMs = FAST_CONNECT_TIMEOUT_MS,
                readTimeoutMs = FAST_HTML_READ_TIMEOUT_MS,
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            return if (isUnreachableNetwork(error)) {
                networkFailure("抖音分享页读取失败（${explicitNetworkMessage(error)}）")
            } else {
                needsForeground(MediaResolveError.SSR_MISSING, "抖音分享页读取失败（${networkReason(error)}）")
            }
        }
        if (response.status !in 200..299) return when (response.status) {
            403, 412 -> needsForeground(MediaResolveError.ACCESS_BLOCKED,
                "抖音分享页访问失败（HTTP ${response.status}），可在前台完成验证后重试")
            else -> needsForeground(MediaResolveError.ACCESS_BLOCKED,
                "抖音分享页访问失败（HTTP ${response.status}），可登录后重试")
        }
        val resolved = parseDouyin(response.body.orEmpty(), kind == "video", id).copy(imageHeaders = headers)
        val source = resolved.video ?: return resolved
        val mediaHeaders = mapOf("User-Agent" to MOBILE_SAFARI_UA)
        val final = try {
            http.get(
                URI(source.url), mediaHeaders + ("Range" to "bytes=0-0"), platform::acceptsResource,
                connectTimeoutMs = FAST_CONNECT_TIMEOUT_MS,
                readTimeoutMs = FAST_CDN_READ_TIMEOUT_MS,
            ) { _, _, _ -> Unit }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            return if (isUnreachableNetwork(error)) {
                networkFailure("抖音视频流探测失败（${explicitNetworkMessage(error)}）")
            } else {
                needsForeground(MediaResolveError.VIDEO_REDIRECT,
                    "抖音视频流跳转失败（${networkReason(error)}），可保存视频后用相册导入")
            }
        }
        if (final.status !in 200..299) return needsForeground(MediaResolveError.VIDEO_REDIRECT,
            "抖音视频流不可用（HTTP ${final.status}），可保存视频后用相册导入")
        return resolved.copy(video = MediaSource(final.uri.toASCIIString(), mediaHeaders))
    }

    private fun mediaCookie(url: String): String? =
        webUri(url)?.takeIf { it.scheme == "https" }?.let { cookieFor(it.toASCIIString()) }

    private data class BiliResponse(val code: String, val data: JSONObject?)

    companion object {
        private val biliPath = Regex("""/video/(BV[0-9A-Za-z]{10}|av[0-9]+)(?:/|$)""")
        private val xhsPath = Regex("""/(?:explore|discovery/item)/([0-9A-Za-z]+)(?:/|$)""")
        private val douyinIdQuery = Regex("""(?:^|&)(?:aweme_id|video_id)=([0-9]+)(?:&|$)""")
        private val douyinPath = Regex("""/(?:share/)?(video|note|slides)/([0-9]+)(?:/|$)""")
        private val initialState = Regex("""\bwindow\s*\.\s*__INITIAL_STATE__\s*=\s*([\s\S]*?)</script\s*>""", RegexOption.IGNORE_CASE)
        private val routerData = Regex("""\bwindow\s*\.\s*_ROUTER_DATA\s*=\s*([\s\S]*?)</script\s*>""", RegexOption.IGNORE_CASE)
        private val renderData = Regex("""<script\b[^>]*\bid\s*=\s*['"]RENDER_DATA['"][^>]*>([\s\S]*?)</script\s*>""", RegexOption.IGNORE_CASE)
        // Consume string literals first so a post containing ":undefined" is preserved verbatim.
        private val undefined = Regex(""""(?:\\.|[^"\\])*"|([:\[,])\s*undefined\b""")
        private val htmlVideoType = Regex(
            """<meta\b(?=[^>]*\b(?:property|name)\s*=\s*["']og:type["'])(?=[^>]*\bcontent\s*=\s*["'][^"']*video)[^>]*>""",
            RegexOption.IGNORE_CASE,
        )
        private val noWatermark = Regex("""(/)playwm(?=[/?#]|$)""")
        private const val JSON_LIMIT = 1024 * 1024
        private const val HTML_LIMIT = 6 * 1024 * 1024
        internal const val DESKTOP_CHROME_UA =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        internal const val MOBILE_SAFARI_UA =
            "Mozilla/5.0 (iPhone; CPU iPhone OS 17_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.5 Mobile/15E148 Safari/604.1"
        internal const val FAST_CONNECT_TIMEOUT_MS = 5_000
        internal const val FAST_HTML_READ_TIMEOUT_MS = 7_000
        internal const val FAST_CDN_READ_TIMEOUT_MS = 5_000
        private val sessionCookieDomains = setOf(
            "douyin.com", "iesdouyin.com", "snssdk.com", "douyinvod.com",
            "bilibili.com", "bilivideo.com", "xiaohongshu.com", "xhscdn.com",
        )
        private val platformChallengePattern = Regex(
            """滑块|拖动验证|安全验证|请登录|captcha|verify|secsdk|baxia|passport|安全校验|请完成验证""",
            RegexOption.IGNORE_CASE,
        )

        internal fun bilibiliVideoId(uri: URI): String? =
            uri.takeIf { it.hostWithin("bilibili.com") }?.path?.let(biliPath::find)?.groupValues?.get(1)

        internal fun parseXiaohongshu(html: String, id: String): ResolvedMedia {
            val platform = SocialPlatform.XHS
            val raw = initialState.find(html)?.groupValues?.get(1)
                ?: return needsForeground(MediaResolveError.SSR_MISSING, "小红书触发风控或分享页未返回笔记数据")
            val cleaned = undefined.replace(raw) { match -> match.groups[1]?.value?.plus("null") ?: match.value }
            val root = json(cleaned) ?: return needsForeground(MediaResolveError.SSR_INVALID, "小红书笔记数据解析失败")
            val note = findXhsNote(root, id)
                ?: return needsForeground(MediaResolveError.SSR_MISSING, "小红书分享页未返回该笔记")
            val images = filterPostImages(note.optJSONArray("imageList").objects().asSequence().flatMap {
                sequenceOf(it.string("urlDefault"), it.string("urlPre"))
            }, platform)
            val stream = videoUrlFromJson(note, platform)
            val video = stream != null || note.string("type").equals("video", ignoreCase = true) ||
                findValuesByKey(note, "video").any { it != JSONObject.NULL } || htmlVideoType.containsMatchIn(html)
            val kind = if (video) ResolvedMediaType.VIDEO else ResolvedMediaType.IMAGE_POST
            val anchored = ResolvedMedia(kind, note.string("title"), note.string("desc"), coverUrl = images.firstOrNull())
            return when {
                stream != null -> anchored.copy(video = MediaSource(stream))
                !video && note.string("type") == "normal" && images.isNotEmpty() -> anchored.copy(imageUrls = images)
                else -> needsForeground(MediaResolveError.VIDEO_URL, "小红书分享页未返回可用的媒体")
            }
        }

        internal fun parseDouyin(html: String, videoPage: Boolean, id: String): ResolvedMedia {
            val platform = SocialPlatform.DOUYIN
            val raw = routerData.find(html)?.groupValues?.get(1)
            val render = renderData.find(html)?.groupValues?.get(1)
            if (raw == null && render == null) return needsForeground(MediaResolveError.SSR_MISSING,
                "抖音分享页未返回作品数据，可保存视频后用相册导入")
            val router = json(raw)
            val item = router?.let { findDouyinItem(it, id) } ?: render?.let {
                val decoded = runCatching { URLDecoder.decode(it.trim(), "UTF-8") }.getOrNull()
                json(decoded)?.let { root -> findDouyinItem(root, id) }
            } ?: return needsForeground(MediaResolveError.SSR_INVALID, "抖音分享页未解析到该作品，可保存视频后用相册导入")
            val images = filterPostImages(item.optJSONArray("images").objects().asSequence().flatMap {
                val candidates = it.optJSONObject("download_url_list")?.optJSONArray("url_list").strings() +
                    it.optJSONArray("download_url_list").strings() + it.optJSONArray("url_list").strings()
                candidates.asSequence()
            }, platform)
            val video = item.optJSONObject("video")
            val stream = videoUrlFromJson(item, platform)
            val imagePost = !videoPage && stream == null && images.isNotEmpty() || images.isNotEmpty() &&
                item.optInt("aweme_type") in setOf(68, 150)
            val kind = if (imagePost) ResolvedMediaType.IMAGE_POST else ResolvedMediaType.VIDEO
            val anchored = ResolvedMedia(kind, item.string("title").ifBlank { item.string("caption") }, item.string("desc"),
                coverUrl = images.firstOrNull() ?: video?.optJSONObject("cover")?.optJSONArray("url_list").strings()
                    .firstNotNullOfOrNull { mediaUrl(it, platform) })
            return when {
                imagePost -> anchored.copy(imageUrls = images)
                stream != null -> anchored.copy(video = MediaSource(stream))
                else -> needsForeground(MediaResolveError.VIDEO_URL, "抖音分享页未返回视频流")
            }
        }

        private fun findXhsNote(root: JSONObject, id: String): JSONObject? =
            findValuesByKey(root, "noteDetailMap").filterIsInstance<JSONObject>().firstNotNullOfOrNull { map ->
                map.optJSONObject(id)?.optJSONObject("note")
            } ?: jsonTree(root).filterIsInstance<JSONObject>().firstOrNull { it.string("noteId") == id && it.has("type") }

        private fun findDouyinItem(root: JSONObject, id: String): JSONObject? =
            jsonTree(root).filterIsInstance<JSONObject>().firstOrNull { node ->
                node.string("aweme_id").ifBlank { node.string("awemeId") } == id &&
                    (node.has("video") || node.has("images") || findValuesByKey(node, "play_addr").any())
            } ?: findValuesByKey(root, "item_list").filterIsInstance<JSONArray>().firstNotNullOfOrNull { items ->
                items.objects().singleOrNull()?.takeIf { it.string("aweme_id").isBlank() && it.string("awemeId").isBlank() }
            }

        internal fun findValuesByKey(jsonElement: Any, targetKey: String): Sequence<Any> =
            jsonTree(jsonElement).filterIsInstance<JSONObject>().mapNotNull { it.opt(targetKey) }

        private fun jsonTree(node: Any, depth: Int = 0): Sequence<Any> = sequence {
            yield(node)
            if (depth < 64) when (node) {
                is JSONObject -> node.keys().forEach { key -> node.opt(key)?.let { yieldAll(jsonTree(it, depth + 1)) } }
                is JSONArray -> for (i in 0 until node.length()) {
                    val child = node.optJSONObject(i) ?: node.optJSONArray(i)
                    if (child != null) yieldAll(jsonTree(child, depth + 1))
                }
            }
        }

        private fun videoUrlFromJson(root: JSONObject, platform: SocialPlatform): String? {
            fun strings(key: String) = findValuesByKey(root, key).filterIsInstance<String>()
            return when (platform) {
                SocialPlatform.XHS -> {
                    val original = strings("originVideoKey").mapNotNull { raw ->
                        val key = raw.trim().trimStart('/')
                        if (key.isNotBlank() && "://" !in key) mediaUrl("https://sns-video-bd.xhscdn.com/$key", platform)
                        else null
                    }.firstOrNull()
                    original ?: (strings("masterUrl") + findValuesByKey(root, "backupUrls").filterIsInstance<JSONArray>()
                        .flatMap { it.strings().asSequence() }).firstNotNullOfOrNull { mediaUrl(it, platform) }
                }
                SocialPlatform.DOUYIN -> findValuesByKey(root, "play_addr").filterIsInstance<JSONObject>()
                    .flatMap { findValuesByKey(it, "url_list").filterIsInstance<JSONArray>() }
                    .flatMap { it.strings().asSequence() }
                    .firstNotNullOfOrNull { mediaUrl(it.replace(noWatermark, "/play"), platform) }
                else -> null
            }
        }

        internal fun pageVideoUrl(platform: SocialPlatform, pageUrl: String, snapshot: String): String? {
            val page = webUri(pageUrl)?.takeIf(platform::acceptsPage) ?: return null
            if (snapshot.length > HTML_LIMIT) return null
            val root = json(snapshot) ?: return null
            val state = root.optJSONObject("state")
            val item = when (platform) {
                SocialPlatform.XHS -> state?.let { xhsPath.find(page.path.orEmpty())?.groupValues?.get(1)?.let { id -> findXhsNote(it, id) } }
                SocialPlatform.DOUYIN -> state?.let { douyinPath.find(page.path.orEmpty())?.groupValues?.get(2)?.let { id -> findDouyinItem(it, id) } }
                else -> null
            }
            return item?.let { videoUrlFromJson(it, platform) } ?: networkVideoUrl(platform, root.string("src"))
        }

        internal fun networkVideoUrl(platform: SocialPlatform, raw: String): String? {
            if (raw.startsWith("blob:", ignoreCase = true)) return null
            val uri = webUri(raw)?.takeIf(platform::acceptsResource) ?: return null
            val path = uri.path.orEmpty().lowercase()
            val xhsVideo = uri.hostWithin("xhscdn.com") &&
                (uri.host.orEmpty().startsWith("sns-video") || path.contains("/video/") || path.contains("/stream/"))
            val host = uri.host.orEmpty().lowercase(Locale.ROOT)
            val douyinVideo = uri.hostWithin("douyinvod.com") || uri.hostWithin("zjcdn.com") ||
                host.contains("bytevcloud") ||
                (uri.hostWithin("snssdk.com") && (path.contains("/play") || path.contains("/aweme/"))) ||
                path.startsWith("/aweme/v1/play")
            if (path.substringAfterLast('/').substringAfterLast('.', "") in setOf("m3u8", "mpd", "m4s", "jpg", "jpeg", "webp", "png")) return null
            if (!path.endsWith(".mp4") && !(platform == SocialPlatform.XHS && xhsVideo) &&
                !(platform == SocialPlatform.DOUYIN && douyinVideo)) return null
            return mediaUrl(raw, platform)
        }

        internal fun capturedMedia(
            platform: SocialPlatform, raw: String, cookie: String?, pageUrl: String? = null,
            captureHeaders: Map<String, String> = emptyMap(),
        ): MediaSource? {
            if (platform !in setOf(SocialPlatform.XHS, SocialPlatform.DOUYIN)) return null
            val url = mediaUrl(raw, platform) ?: return null
            val ua = captureHeaders["User-Agent"]
                ?: if (platform == SocialPlatform.XHS) DESKTOP_CHROME_UA else MOBILE_SAFARI_UA
            val referer = captureHeaders["Referer"]
                ?: pageUrl?.let { webUri(it)?.toASCIIString() }
                ?: platform.homeUrl
            val headers = platformHeaders(platform, ua).toMutableMap().apply {
                put("Referer", referer)
                captureHeaders.forEach { (key, value) ->
                    if (key.equals("Cookie", true) || key.equals("User-Agent", true) || key.equals("Referer", true)) {
                        put(key, value)
                    }
                }
            }
            val scopedCookie = (captureHeaders["Cookie"] ?: cookie)?.takeIf {
                url.startsWith("https://") && mediaHostAllowsSessionCookie(url) &&
                    it.length <= 32_768 && '\r' !in it && '\n' !in it
            }
            return MediaSource(url, if (scopedCookie.isNullOrBlank()) headers else headers + ("Cookie" to scopedCookie))
        }

        internal fun filterPostImages(urls: Sequence<String>, platform: SocialPlatform): List<String> {
            val blocked = Regex(
                """/(?:avatar|emoji|icon|logo|favicon|thumb|thumbnail|preview|watermark)(?:[/._-]|$)|/preview\.""",
                RegexOption.IGNORE_CASE,
            )
            return urls.mapNotNull { raw -> mediaUrl(raw, platform) }
                .filterNot { blocked.containsMatchIn(it) }
                .distinct()
                .take(9)
                .toList()
        }

        internal fun platformHeaders(platform: SocialPlatform, ua: String) = mapOf(
            "User-Agent" to ua, "Referer" to platform.homeUrl,
            "Accept" to "text/html,application/json;q=0.9,*/*;q=0.8", "Accept-Language" to "zh-CN,zh;q=0.9",
        )

        private fun mediaUrl(raw: String, platform: SocialPlatform): String? =
            webUri(if (raw.startsWith("//")) "https:$raw" else raw)
                ?.takeIf(platform::acceptsResource)?.toASCIIString()
        private fun json(raw: String?): JSONObject? = raw?.let {
            runCatching { JSONObject(it.trim().trimEnd(';').trim()) }.getOrNull()
        }

        internal fun snapshotHitPlatformChallenge(wallText: String): Boolean =
            platformChallengePattern.containsMatchIn(wallText)

        private fun mediaHostAllowsSessionCookie(mediaUrl: String): Boolean {
            val host = webUri(mediaUrl)?.host.orEmpty().lowercase(Locale.ROOT)
            return sessionCookieDomains.any { host == it || host.endsWith(".$it") }
        }

        private fun needsForeground(code: MediaResolveError, message: String) =
            ResolvedMedia(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, failure = MediaResolveFailure(code, message))

        private fun networkFailure(message: String) =
            ResolvedMedia(ResolvedMediaType.UNKNOWN, failure = MediaResolveFailure(MediaResolveError.SHARE_REDIRECT, message))

        private fun isUnreachableNetwork(error: Exception): Boolean = when (error) {
            is UnknownHostException, is NoRouteToHostException, is ConnectException -> true
            else -> false
        }

        private fun ResolvedMedia.fail(code: MediaResolveError, message: String) =
            copy(failure = MediaResolveFailure(code, message))

        private fun explicitNetworkMessage(error: Exception) = when (error) {
            is UnknownHostException -> "域名不可达"
            is NoRouteToHostException -> "网络不可达"
            is ConnectException -> "无法连接"
            is SocketTimeoutException -> "网络超时"
            else -> "网络异常"
        }

        private fun networkReason(error: Exception) = explicitNetworkMessage(error)
    }
}

internal fun Map<String, String>.withCookies(cookies: Map<String, String>): Map<String, String> =
    if (cookies.isEmpty()) this else this + ("Cookie" to cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })

private suspend fun <T> attempt(action: suspend () -> T): T? = try {
    action()
} catch (error: CancellationException) {
    throw error
} catch (_: Exception) {
    currentCoroutineContext().ensureActive()
    null
}

internal fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

private fun JSONArray?.strings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter(String::isNotBlank)

private fun JSONObject.string(key: String): String = (opt(key) as? String).orEmpty()
