package com.dspro.android.network

import java.util.Locale

internal enum class StreamKind { AUDIO, VIDEO, UNKNOWN }

internal object StreamUrlClassifier {
    private val staticExtensions = setOf("js", "css", "json", "svg", "ico", "jpeg", "jpg", "png",
        "webp", "gif", "avif", "woff", "woff2", "ttf", "vtt", "xml", "html", "m3u8", "mpd", "ts")
    private val blobMimes = setOf("", "application/octet-stream", "binary/octet-stream", "application/mp4")
    private val excludedPaths = Regex("""(?:^|[/_.-])(?:analytics|telemetry|log|tracking|tracker|beacon|pixel|probe|ping|ads|ad|speedtest)(?:[/_.-]|$)""")
    private val biliDashId = Regex("""(?:^|[-_/])(30[0-9]{3})(?:\.m4s)$""")
    private val seoBoilerplate = listOf(
        "抖音，记录美好生活", "抖音-记录美好生活", "抖音是一个帮助用户表达自我", "抖音官方网站",
        "小红书，你的生活指南", "小红书是年轻人的生活方式平台", "小红书 - 你的生活指南",
        "哔哩哔哩是国内知名的视频弹幕网站", "哔哩哔哩 (゜-゜)つロ 干杯", "bilibili is a video sharing",
    )
    private val genericTitles = setOf("抖音", "小红书", "哔哩哔哩", "b站", "bilibili", "youtube", "短视频", "视频详情")

    fun isSeoPlaceholder(text: String): Boolean {
        val value = text.trim().lowercase(Locale.ROOT)
        return value in genericTitles || seoBoilerplate.any(value::startsWith)
    }

    fun classify(url: String, contentType: String? = null, contentLength: Long? = null): StreamKind? {
        val uri = webUri(url) ?: return null
        if (contentLength != null && contentLength in 0 until 10 * 1024L) return null
        val path = uri.path.orEmpty().lowercase(Locale.ROOT)
        val name = path.substringAfterLast('/')
        val extension = name.substringAfterLast('.', "")
        if (extension in staticExtensions || excludedPaths.containsMatchIn(path)) return null
        val mime = contentType.orEmpty().substringBefore(';').trim().lowercase(Locale.ROOT)
        return when {
            mime.startsWith("audio/") -> StreamKind.AUDIO
            mime.startsWith("video/") -> StreamKind.VIDEO
            mime !in blobMimes -> null
            extension in setOf("m4a", "mp3", "aac") -> StreamKind.AUDIO
            extension in setOf("mp4", "webm", "mov", "m4v") -> StreamKind.VIDEO
            extension == "m4s" && (uri.hostWithin("bilivideo.com") || uri.hostWithin("bilivideo.cn")) -> {
                val id = biliDashId.find(path)?.groupValues?.get(1)?.toInt()
                when (id) {
                    in 30200..30299 -> StreamKind.AUDIO
                    in 30000..30199 -> StreamKind.VIDEO
                    else -> StreamKind.UNKNOWN
                }
            }
            uri.hostWithin("googlevideo.com") || uri.hostWithin("douyinvod.com") || uri.hostWithin("zjcdn.com") ||
                uri.host.orEmpty().contains("bytevcloud") || uri.hostWithin("xhscdn.com") ||
                uri.hostWithin("xhscdn.net") || uri.hostWithin("bilivideo.com") ||
                uri.hostWithin("bilivideo.cn") || path.contains("/aweme/v1/play") ||
                (uri.hostWithin("snssdk.com") && path.contains("/play")) -> StreamKind.UNKNOWN
            else -> null
        }
    }
}
