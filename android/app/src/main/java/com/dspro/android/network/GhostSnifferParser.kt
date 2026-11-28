package com.dspro.android.network

import org.json.JSONObject
import java.net.URI
import java.util.Locale

internal const val MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

internal const val PLATFORM_LOGIN_ERROR = "平台触发验证，点「已保存的网页会话」重新验证后重试"

internal enum class SocialPlatform(val label: String, val homeUrl: String, vararg val domains: String) {
    DOUYIN("抖音", "https://www.douyin.com/", "douyin.com", "iesdouyin.com"),
    XHS("小红书", "https://www.xiaohongshu.com/", "xiaohongshu.com", "xhslink.com", "xhslink.cn"),
    BILIBILI("B站", "https://www.bilibili.com/", "bilibili.com", "b23.tv"),
    YOUTUBE("YouTube", "https://www.youtube.com/", "youtube.com", "youtu.be");

    fun acceptsPage(url: URI): Boolean = domains.any { url.hostWithin(it) }

    fun acceptsResource(url: URI): Boolean = acceptsPage(url) || when (this) {
        DOUYIN -> douyinResources
        XHS -> xhsResources
        BILIBILI -> bilibiliResources
        YOUTUBE -> youtubeResources
    }.any { url.hostWithin(it) }

    companion object {
        private val douyinResources = setOf("douyinpic.com", "douyinvod.com", "douyincdn.com", "douyinstatic.com",
            "douyinliving.com", "byteimg.com", "bytedance.com", "bytecdn.cn", "bytevcloud.com", "bytednsdoc.com",
            "snssdk.com", "pstatp.com", "zijieapi.com", "zjcdn.com", "ixigua.com", "365yg.com", "amemv.com")
        private val xhsResources = setOf("xhscdn.com", "xhs.cn", "xhscdn.net")
        private val youtubeResources = setOf("googlevideo.com", "ytimg.com")
        private val bilibiliResources = setOf("bilivideo.com", "bilivideo.cn", "hdslb.com", "biliapi.com", "biliapi.net")
    }
}

internal fun URI.hostWithin(domain: String): Boolean {
    val host = host.orEmpty().lowercase(Locale.ROOT)
    return host == domain || host.endsWith(".$domain")
}

internal fun webUri(value: String): URI? = runCatching { URI(value.trim()) }.getOrNull()?.takeIf {
    it.scheme?.lowercase(Locale.ROOT) in setOf("http", "https") && !it.host.isNullOrEmpty() &&
        it.userInfo == null && it.port in setOf(-1, 80, 443) && value.length <= 4096
}

internal data class SniffedMediaResult(
    val platform: String,
    val title: String,
    val description: String,
    val videoStreamUrl: String? = null,
    val imageUrls: List<String> = emptyList(),
    val refererUrl: String,
    val hitLoginWall: Boolean = false,
    val coverUrl: String? = null,
    val audioStreamUrl: String? = null,
)

internal object GhostSnifferParser {
    private val walls = listOf("登录后查看", "登录后观看", "验证码", "滑动拼图", "滑块验证", "安全验证", "请完成验证")
    private val avatar = Regex("""/(?:avatars?|emoji|icons?|logos?|favicon)(?:[/._-]|$)""", RegexOption.IGNORE_CASE)
    private val whitespace = Regex("""\s+""")

    fun platform(url: String): SocialPlatform? = streamPlatform(url)?.takeUnless { it == SocialPlatform.YOUTUBE }

    fun streamPlatform(url: String): SocialPlatform? = webUri(url)?.let { uri ->
        SocialPlatform.entries.firstOrNull { it.acceptsPage(uri) }
    }

    fun parse(json: String, platform: SocialPlatform, referer: String): SniffedMediaResult? {
        if (json.length > 160_000) return null
        val value = runCatching { JSONObject(json) }.getOrNull() ?: return null
        fun string(key: String) = (value.opt(key) as? String).orEmpty()
        fun clean(text: String, limit: Int) = text.replace(whitespace, " ").trim().take(limit)
        fun media(url: String) = webUri(url)?.takeIf(platform::acceptsResource)
        fun image(url: String) = media(url)?.takeUnless { avatar.containsMatchIn(it.path.orEmpty()) }?.toASCIIString()

        val title = clean(string("title"), 160).takeUnless(StreamUrlClassifier::isSeoPlaceholder).orEmpty()
        val description = clean(string("description"), 12_000)
        val body = string("body").trim().take(12_000).takeUnless(StreamUrlClassifier::isSeoPlaceholder).orEmpty()
        val wall = value.optBoolean("hitLoginWall") || walls.any {
            it in string("wallText") || it in description || it in title
        }
        val images = value.optJSONArray("imageUrls")
        val imageUrls = if (images == null) emptyList() else (0 until minOf(images.length(), 30))
            .asSequence().mapNotNull { image(images.optString(it)) }.distinct().take(9).toList()
        val authoredText = body.ifBlank { description.takeUnless { wall || StreamUrlClassifier.isSeoPlaceholder(it) }.orEmpty() }
            .takeUnless { text -> walls.any { it in text } }.orEmpty()
        return SniffedMediaResult(
            platform.name, title, authoredText, media(string("videoStreamUrl"))?.toASCIIString(), imageUrls,
            referer, wall, image(string("coverUrl")), media(string("audioStreamUrl"))?.toASCIIString(),
        )
    }
}
