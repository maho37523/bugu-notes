package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.hasLoginCookie
import com.dspro.android.network.platformCookies
import com.dspro.android.network.webUri
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.URLDecoder
import java.net.UnknownHostException
import kotlin.coroutines.cancellation.CancellationException

internal class DouyinShareResolver(
    private val http: HttpRedirectClient,
    private val cookieFor: (String) -> String?,
) {
    suspend fun resolve(uri: URI): ResolvedMedia {
        val platform = SocialPlatform.DOUYIN
        val mobileHeaders = platformHeaders(platform, PlatformMediaResolver.MOBILE_SAFARI_UA)
        val identity = DouyinSharePage.identity(uri)
        val landing = identity ?: try {
            http.read(
                uri, mobileHeaders, platform::acceptsPage, 0,
                stopAt = { DouyinSharePage.identity(it) != null },
                cookieAllowed = platform::acceptsPage,
                cookiesForHop = { cookieFor(it.toASCIIString()) },
                connectTimeoutMs = PlatformMediaResolver.FAST_CONNECT_TIMEOUT_MS,
                readTimeoutMs = PlatformMediaResolver.FAST_HTML_READ_TIMEOUT_MS,
            ).uri.let { DouyinSharePage.identity(it) }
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
        val parsed = landing
            ?: return needsForeground(MediaResolveError.SHARE_REDIRECT, "抖音分享链接未解析到作品编号")
        val (id, kind) = parsed
        val page = URI("https://www.iesdouyin.com/share/$kind/$id/")
        suspend fun fetchShare(headers: Map<String, String>): ResolvedMedia? {
            val response = try {
                http.read(
                    page, headers, platform::acceptsPage, DouyinSharePage.HTML_LIMIT,
                    cookieAllowed = platform::acceptsPage,
                    cookiesForHop = { cookieFor(it.toASCIIString()) },
                    connectTimeoutMs = PlatformMediaResolver.FAST_CONNECT_TIMEOUT_MS,
                    readTimeoutMs = PlatformMediaResolver.FAST_HTML_READ_TIMEOUT_MS,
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
            val resolved = DouyinSharePage.parse(response.body.orEmpty(), kind == "video", id).copy(imageHeaders = headers)
            if (resolved.mediaType != ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT && resolved.video != null) return resolved
            val itemInfo = loadDouyinItemInfo(id, headers, kind == "video")
            if (itemInfo != null && (itemInfo.video != null || itemInfo.mediaType == ResolvedMediaType.IMAGE_POST)) {
                return itemInfo.copy(
                    title = itemInfo.title.ifBlank { resolved.title },
                    pageText = itemInfo.pageText.ifBlank { resolved.pageText },
                    imageHeaders = headers,
                )
            }
            return when {
                resolved.failure != null && resolved.video == null -> resolved
                itemInfo?.failure != null -> itemInfo
                else -> resolved
            }
        }
        val mobileResolved = fetchShare(mobileHeaders)
            ?: return needsForeground(MediaResolveError.SSR_MISSING, "抖音分享页无响应")
        if (mobileResolved.mediaType != ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT && mobileResolved.video != null) {
            return finalizeDouyinStream(mobileResolved, platform)
        }
        val cookies = platformCookies(platform, cookieFor)
        if (platform.hasLoginCookie(cookies)) {
            val deskHeaders = platformHeaders(platform, PlatformMediaResolver.DESKTOP_CHROME_UA).withCookies(cookies)
            val deskResolved = fetchShare(deskHeaders)
            if (deskResolved != null && deskResolved.mediaType != ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT &&
                deskResolved.video != null) {
                return finalizeDouyinStream(deskResolved, platform)
            }
        }
        return mobileResolved
    }

    private suspend fun finalizeDouyinStream(resolved: ResolvedMedia, platform: SocialPlatform): ResolvedMedia {
        val candidates = buildList {
            resolved.video?.let(::add)
            addAll(resolved.fallbackVideos)
        }.distinctBy { it.url }
        if (candidates.isEmpty()) return resolved
        val probeHeaders = platformHeaders(platform, PlatformMediaResolver.MOBILE_SAFARI_UA)
        var lastStatus: Int? = null
        var lastError: Exception? = null
        for (source in candidates) {
            val headers = probeHeaders + source.headers + ("Range" to "bytes=0-0")
            val final = try {
                http.get(
                    URI(source.url), headers, platform::acceptsResource,
                    connectTimeoutMs = PlatformMediaResolver.FAST_CONNECT_TIMEOUT_MS,
                    readTimeoutMs = PlatformMediaResolver.FAST_CDN_READ_TIMEOUT_MS,
                ) { _, _, _ -> Unit }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                lastError = error
                continue
            }
            if (final.status in 200..299) {
                val mediaHeaders = probeHeaders + source.headers
                return resolved.copy(
                    video = MediaSource(final.uri.toASCIIString(), mediaHeaders),
                    fallbackVideos = candidates.filter { it.url != source.url },
                )
            }
            lastStatus = final.status
        }
        lastError?.let { error ->
            return if (isUnreachableNetwork(error)) {
                networkFailure("抖音视频流探测失败（${explicitNetworkMessage(error)}）")
            } else {
                needsForeground(
                    MediaResolveError.VIDEO_REDIRECT,
                    "抖音视频流跳转失败（${httpProbeReason(error)}），可保存视频后用相册导入",
                )
            }
        }
        return needsForeground(
            MediaResolveError.VIDEO_REDIRECT,
            "抖音视频流不可用（HTTP ${lastStatus ?: 0}），可保存视频后用相册导入",
        )
    }

    private suspend fun loadDouyinItemInfo(id: String, headers: Map<String, String>, videoPage: Boolean): ResolvedMedia? {
        val response = attemptRead {
            http.read(
                URI("https://www.iesdouyin.com/web/api/v2/aweme/iteminfo/?item_ids=$id"),
                headers, SocialPlatform.DOUYIN::acceptsPage, DouyinSharePage.JSON_LIMIT,
                cookieAllowed = SocialPlatform.DOUYIN::acceptsPage,
                cookiesForHop = { cookieFor(it.toASCIIString()) },
                connectTimeoutMs = PlatformMediaResolver.FAST_CONNECT_TIMEOUT_MS,
                readTimeoutMs = PlatformMediaResolver.FAST_HTML_READ_TIMEOUT_MS,
            )
        } ?: return null
        if (response.status !in 200..299 || response.body.isNullOrBlank()) {
            return needsForeground(
                if (response.status in setOf(403, 412)) MediaResolveError.ACCESS_BLOCKED else MediaResolveError.SSR_MISSING,
                when (response.status) {
                    in setOf(403, 412) -> "抖音作品详情访问失败（HTTP ${response.status}），可在前台完成验证后重试"
                    0 -> "抖音作品详情无响应，可点「页面提取」打开原链接"
                    else -> "抖音作品详情读取失败（HTTP ${response.status}）"
                },
            ).takeIf { videoPage }
        }
        val item = json(response.body)?.optJSONArray("item_list").objects().firstOrNull { node ->
            val itemId = DouyinSharePage.itemId(node)
            itemId.isBlank() || itemId == id
        } ?: return needsForeground(MediaResolveError.SSR_MISSING, "抖音作品详情未返回该作品")
        return DouyinSharePage.materialize(item, videoPage)
    }

    private suspend fun <T> attemptRead(action: suspend () -> T): T? = try {
        action()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }
}

internal object DouyinSharePage {
    const val JSON_LIMIT = 1024 * 1024
    const val HTML_LIMIT = 6 * 1024 * 1024
    private val douyinIdQuery = Regex("""(?:^|&)(?:aweme_id|video_id|modal_id|item_id)=([0-9]+)(?:&|$)""")
    private val douyinPath = Regex("""/(?:share/)?(video|note|slides)/([0-9]+)(?:/|$)""")
    private val douyinPlayKeys = listOf("play_addr", "play_addr_h264", "play_addr_lowbr", "download_addr", "playAddr")
    private val routerData = Regex("""\bwindow\s*\.\s*_ROUTER_DATA\s*=\s*([\s\S]*?)</script\s*>""", RegexOption.IGNORE_CASE)
    private val renderData = Regex("""<script\b[^>]*\bid\s*=\s*['"]RENDER_DATA['"][^>]*>([\s\S]*?)</script\s*>""", RegexOption.IGNORE_CASE)
    private val noWatermark = Regex("""(/)playwm(?=[/?#]|$)""")

    fun identity(uri: URI): Pair<String, String>? {
        val match = douyinPath.find(uri.path.orEmpty())
        if (match != null) {
            val kind = match.groupValues[1].let { if (it == "slides") "note" else it }
            return match.groupValues[2] to kind
        }
        douyinIdQuery.find(uri.rawQuery.orEmpty())?.groupValues?.get(1)?.let { return it to "video" }
        return null
    }

    fun itemId(node: JSONObject): String = node.optString("aweme_id").ifBlank { node.optString("awemeId") }

    fun parse(html: String, videoPage: Boolean, id: String): ResolvedMedia {
        val raw = routerData.find(html)?.groupValues?.get(1)
        val render = renderData.find(html)?.groupValues?.get(1)
        if (raw == null && render == null) return needsForeground(MediaResolveError.SSR_MISSING,
            "抖音分享页未返回作品数据，可保存视频后用相册导入")
        val router = json(raw)
        val item = router?.let { findDouyinItem(it, id) } ?: render?.let {
            val decoded = runCatching { URLDecoder.decode(it.trim(), "UTF-8") }.getOrNull()
            json(decoded)?.let { root -> findDouyinItem(root, id) }
        } ?: return needsForeground(MediaResolveError.SSR_INVALID, "抖音分享页未解析到该作品，可保存视频后用相册导入")
        return materialize(item, videoPage)
    }

    fun materialize(item: JSONObject, videoPage: Boolean): ResolvedMedia {
        val platform = SocialPlatform.DOUYIN
        val images = PlatformMediaResolver.filterPostImages(item.optJSONArray("images").objects().asSequence().flatMap {
            val candidates = it.optJSONObject("download_url_list")?.optJSONArray("url_list").asStrings() +
                it.optJSONArray("download_url_list").asStrings() + it.optJSONArray("url_list").asStrings()
            candidates.asSequence()
        }, platform)
        val video = item.optJSONObject("video")
        val streams = videoUrlsFromItem(item)
        val stream = streams.firstOrNull()
        val imagePost = !videoPage && stream == null && images.isNotEmpty() || images.isNotEmpty() &&
            item.optInt("aweme_type") in setOf(68, 150)
        val kind = if (imagePost) ResolvedMediaType.IMAGE_POST else ResolvedMediaType.VIDEO
        val anchored = ResolvedMedia(
            kind,
            item.optString("title").ifBlank { item.optString("caption") },
            item.optString("desc"),
            coverUrl = images.firstOrNull() ?: video?.optJSONObject("cover")?.optJSONArray("url_list").asStrings()
                .firstNotNullOfOrNull { mediaUrl(it, platform) },
        )
        return when {
            imagePost -> anchored.copy(imageUrls = images)
            stream != null -> anchored.copy(
                video = MediaSource(stream),
                fallbackVideos = streams.drop(1).map(::MediaSource),
            )
            else -> needsForeground(MediaResolveError.VIDEO_URL, "抖音分享页未返回视频流")
        }
    }

    fun findDouyinItem(root: JSONObject, id: String): JSONObject? {
        fun shaped(node: JSONObject) =
            node.has("video") || node.has("images") || douyinPlayKeys.any { node.opt(it) != null }
        if (id.isNotBlank()) {
            jsonTree(root).filterIsInstance<JSONObject>().firstOrNull { itemId(it) == id && shaped(it) }?.let { return it }
            findValuesByKey(root, "item_list").filterIsInstance<JSONArray>().firstNotNullOfOrNull { items ->
                items.objects().firstOrNull { itemId(it) == id && shaped(it) }
            }?.let { return it }
            findValuesByKey(root, "item_list").filterIsInstance<JSONArray>().firstNotNullOfOrNull { items ->
                items.objects().singleOrNull()?.takeIf { itemId(it).isBlank() && shaped(it) }
            }?.let { return it }
            return null
        }
        return findValuesByKey(root, "item_list").filterIsInstance<JSONArray>().firstNotNullOfOrNull { items ->
            items.objects().singleOrNull()?.takeIf { itemId(it).isBlank() && shaped(it) }
        }
    }

    fun videoUrlFromItem(root: JSONObject): String? = videoUrlsFromItem(root).firstOrNull()

    fun videoUrlsFromItem(root: JSONObject): List<String> = douyinPlayKeys
        .flatMap { key -> findValuesByKey(root, key).filterIsInstance<JSONObject>().flatMap(::playUrlsFromAddr) }
        .distinct()

    fun playUrlFromAddr(addr: JSONObject): String? = playUrlsFromAddr(addr).firstOrNull()

    fun playUrlsFromAddr(addr: JSONObject): List<String> {
        val platform = SocialPlatform.DOUYIN
        val fromList = addr.optJSONArray("url_list").asStrings().mapNotNull {
            mediaUrl(it.replace(noWatermark, "/play"), platform)
        }
        val uri = addr.optString("uri").ifBlank { addr.optString("url_key") }
        val fromUri = if (uri.isBlank()) emptyList() else sequenceOf(
            "https://aweme.snssdk.com/aweme/v1/play/?video_id=$uri&ratio=1080p&line=0",
            "https://www.iesdouyin.com/aweme/v1/play/?video_id=$uri&ratio=1080p&line=0",
        ).mapNotNull { mediaUrl(it.replace(noWatermark, "/play"), platform) }.toList()
        return (fromList + fromUri).distinct()
    }

    private fun findValuesByKey(jsonElement: Any, targetKey: String): Sequence<Any> =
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

    private fun mediaUrl(raw: String, platform: SocialPlatform): String? =
        webUri(if (raw.startsWith("//")) "https:$raw" else raw)?.takeIf(platform::acceptsResource)?.toASCIIString()

    private fun json(raw: String?): JSONObject? = raw?.let {
        runCatching { JSONObject(it.trim().trimEnd(';').trim()) }.getOrNull()
    }

    private fun needsForeground(code: MediaResolveError, message: String) =
        ResolvedMedia(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, failure = MediaResolveFailure(code, message))
}

internal fun foregroundExtractReason(media: ResolvedMedia) =
    media.failure?.message?.takeIf { it.isNotBlank() }?.lineSequence()?.joinToString(" ")?.take(160)

internal object DouyinDirectExtract {
    fun resolve(
        sniffed: com.dspro.android.network.SniffedMediaResult?,
        direct: DirectMediaPayload,
        bindUrl: (String) -> MediaSource?,
    ): Pair<ResolvedMedia?, String?> {
        val stream = (sniffed?.videoStreamUrl?.takeIf { com.dspro.android.network.PlatformMediaSniffer.isHttpMediaUrl(it) }
            ?: direct.videoUrl)?.let(bindUrl)
        if (stream != null) {
            return ResolvedMedia(
                ResolvedMediaType.VIDEO, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(), video = stream,
            ) to null
        }
        if (sniffed?.hitLoginWall == true) {
            return null to com.dspro.android.network.PLATFORM_LOGIN_ERROR
        }
        val images = sniffed?.imageUrls.orEmpty()
        if (images.isNotEmpty()) {
            return ResolvedMedia(
                ResolvedMediaType.IMAGE_POST, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(), imageUrls = images,
            ) to null
        }
        val hasMedia = !direct.videoUrl.isNullOrBlank() || direct.pageExtractJson?.let(::snapshotHasStream) == true
        if (!hasMedia) {
            return null to "页面未捕获到视频流，请在视频页轻点播放后再提取，或保存后用相册导入"
        }
        return defaultDirect(sniffed, direct, bindUrl)
    }

    private fun snapshotHasStream(json: String): Boolean = runCatching {
        val root = org.json.JSONObject(json)
        if (root.optBoolean("hitChallenge")) return false
        PlatformMediaResolver.networkVideoUrl(SocialPlatform.DOUYIN, root.optString("src")) != null
    }.getOrDefault(false)

    private fun defaultDirect(
        sniffed: com.dspro.android.network.SniffedMediaResult?,
        direct: DirectMediaPayload,
        bindUrl: (String) -> MediaSource?,
    ): Pair<ResolvedMedia?, String?> {
        val stream = direct.videoUrl?.let(bindUrl)
        val media = when {
            stream != null -> ResolvedMedia(ResolvedMediaType.VIDEO, video = stream)
            sniffed != null && (sniffed.imageUrls.isNotEmpty() || sniffed.title.isNotBlank()) -> ResolvedMedia(
                ResolvedMediaType.IMAGE_POST, sniffed.title, sniffed.description, imageUrls = sniffed.imageUrls,
            )
            else -> null
        }
        return media to null
    }
}

private fun platformHeaders(platform: SocialPlatform, ua: String) = mapOf(
    "User-Agent" to ua, "Referer" to platform.homeUrl,
    "Accept" to "text/html,application/json;q=0.9,*/*;q=0.8", "Accept-Language" to "zh-CN,zh;q=0.9",
)

private fun needsForeground(code: MediaResolveError, message: String) =
    ResolvedMedia(ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT, failure = MediaResolveFailure(code, message))

private fun networkFailure(message: String) =
    ResolvedMedia(ResolvedMediaType.UNKNOWN, failure = MediaResolveFailure(MediaResolveError.SHARE_REDIRECT, message))

private fun isUnreachableNetwork(error: Exception): Boolean = when (error) {
    is UnknownHostException, is NoRouteToHostException, is ConnectException -> true
    else -> false
}

private fun explicitNetworkMessage(error: Exception) = when (error) {
    is UnknownHostException -> "域名不可达"
    is NoRouteToHostException -> "网络不可达"
    is ConnectException -> "无法连接"
    is SocketTimeoutException -> "网络超时"
    else -> "网络异常"
}

private fun networkReason(error: Exception) = explicitNetworkMessage(error)

private fun httpProbeReason(error: Exception): String = when (error) {
    is IOException -> when {
        error.message?.contains("不属于允许的站点") == true -> "CDN 跳转未放行"
        error.message?.contains("跳转超过") == true -> "播放地址跳转过多"
        error.message?.contains("缺少跳转地址") == true -> "播放地址缺少跳转"
        else -> explicitNetworkMessage(error)
    }
    else -> explicitNetworkMessage(error)
}

private fun json(raw: String?): JSONObject? = raw?.let {
    runCatching { JSONObject(it.trim().trimEnd(';').trim()) }.getOrNull()
}

private fun JSONArray?.asStrings(): List<String> =
    if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter(String::isNotBlank)