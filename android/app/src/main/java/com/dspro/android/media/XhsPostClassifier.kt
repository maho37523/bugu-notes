package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.network.PlatformMediaSniffer
import com.dspro.android.network.SniffedMediaResult
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.webUri
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
internal data class XhsPageSnapshot(
    val isVideoPost: Boolean,
    val videoStreamUrl: String?,
    val hasImageOrDescription: Boolean,
    val isDetailPage: Boolean = false,
    val isLoginPage: Boolean = false,
    val hitLoginWall: Boolean = false,
    val noteType: String = "",
)

internal sealed class DirectPayloadRoute {
    data class Media(val value: ResolvedMedia) : DirectPayloadRoute()
    data class Abort(val message: String) : DirectPayloadRoute()
}

internal object XhsPostClassifier {
    private val whitespace = Regex("""\s+""")
    private val htmlOgVideo = Regex("""<meta\b[^>]*\bproperty\s*=\s*["']og:video(?::url)?["'][^>]*\bcontent\s*=\s*["']([^"']+)""", RegexOption.IGNORE_CASE)
    private val htmlVideoMeta = Regex(
        """<meta\b(?=[^>]*\b(?:property|name)\s*=\s*["']og:type["'])(?=[^>]*\bcontent\s*=\s*["'][^"']*video)[^>]*>|<meta\b[^>]*\bproperty\s*=\s*["']og:video""",
        RegexOption.IGNORE_CASE,
    )
    private val imageSuffix = setOf("jpg", "jpeg", "png", "webp", "avif", "gif", "m3u8", "mpd", "m4s")
    private val blockedImageHosts = listOf("sns-webpic", "sns-img", "sns-avatar")
    private val videoHostPrefixes = listOf("sns-video", "sns-bak", "fe-video", "sns-v")

    fun parseXhsPageSnapshot(json: String): XhsPageSnapshot? = runCatching { JSONObject(json) }.getOrNull()?.let { value ->
        val noteType = value.optString("noteType").trim().lowercase(Locale.ROOT)
        val isVideo = when (noteType) {
            "normal" -> false
            "video" -> true
            else -> value.optBoolean("isVideoPost")
        }
        fun keep(url: String) = PlatformMediaSniffer.isHttpMediaUrl(url) && isXhsVideoUrl(url)
        val stream = buildList {
            value.optJSONArray("videoStreamUrls")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf(::keep)?.let(::add)
            }
            value.optString("videoStreamUrl").trim().takeIf(::keep)?.let(::add)
        }.distinct().firstOrNull()
        XhsPageSnapshot(isVideo, stream,
            value.optString("description").isNotBlank() || value.optString("body").isNotBlank() ||
                value.optJSONArray("imageUrls")?.let { it.length() } ?: 0 > 0,
            value.optBoolean("isDetailPage"), value.optBoolean("isLoginPage"), value.optBoolean("hitLoginWall"), noteType)
    }

    fun xhsMayCaptureImageSnapshot(snapshot: XhsPageSnapshot) =
        !snapshot.hitLoginWall && !snapshot.isLoginPage && snapshot.isDetailPage && !snapshot.isVideoPost &&
            snapshot.hasImageOrDescription && (snapshot.noteType == "normal" || snapshot.noteType.isEmpty())

    internal enum class XhsForegroundAction { IDLE, RELOAD, WAIT_VIDEO, CAPTURE_IMAGE, CAPTURE_VIDEO }

    fun xhsForegroundStep(
        sniffed: SniffedMediaResult?,
        snapshot: XhsPageSnapshot?,
        loginReload: Pair<Boolean, Boolean>,
    ): Pair<Pair<Boolean, Boolean>, XhsForegroundAction> {
        val onLogin = sniffed?.hitLoginWall == true || snapshot?.isLoginPage == true
        if (onLogin) return true to loginReload.second to XhsForegroundAction.IDLE
        if (loginReload.first && !loginReload.second && snapshot?.isDetailPage != true) {
            return true to true to XhsForegroundAction.RELOAD
        }
        val video = sniffed?.videoStreamUrl?.takeIf(PlatformMediaSniffer::isHttpMediaUrl)
        val action = when {
            video != null -> XhsForegroundAction.CAPTURE_VIDEO
            snapshot?.isVideoPost == true -> XhsForegroundAction.WAIT_VIDEO
            snapshot != null && xhsMayCaptureImageSnapshot(snapshot) -> XhsForegroundAction.CAPTURE_IMAGE
            else -> XhsForegroundAction.IDLE
        }
        return loginReload to action
    }

    fun findXhsNote(root: JSONObject, id: String): JSONObject? {
        fun shaped(note: JSONObject) =
            note.has("type") || note.has("video") || note.has("imageList") || note.has("desc") || note.has("title")
        fun idOk(note: JSONObject): Boolean {
            if (id.isBlank()) return false
            val noteId = note.optString("noteId").ifBlank { note.optString("id") }
            return noteId.isBlank() || noteId == id
        }
        root.optJSONObject("noteData")?.let { holder ->
            val mobile = holder.optJSONObject("data")?.optJSONObject("noteData")
                ?: holder.optJSONObject("noteData")
            if (mobile != null && shaped(mobile) && idOk(mobile)) return mobile
        }
        if (id.isBlank()) return null
        return PlatformMediaResolver.findValuesByKey(root, "noteDetailMap").filterIsInstance<JSONObject>()
            .firstNotNullOfOrNull { map -> map.optJSONObject(id)?.optJSONObject("note") }
            ?: PlatformMediaResolver.findValuesByKey(root, "note").filterIsInstance<JSONObject>()
                .flatMap { PlatformMediaResolver.findValuesByKey(it, "noteDetailMap").filterIsInstance<JSONObject>() }
                .firstNotNullOfOrNull { map -> map.optJSONObject(id)?.optJSONObject("note") }
            ?: noteTree(root).filterIsInstance<JSONObject>().firstOrNull {
                it.optString("noteId").ifBlank { it.optString("id") } == id && it.has("type")
            }
    }

    fun extractPostImageUrls(note: JSONObject): Sequence<String> = sequence {
        val list = note.optJSONArray("imageList") ?: return@sequence
        for (i in 0 until list.length()) {
            val item = list.optJSONObject(i) ?: continue
            yield(item.optString("urlDefault"))
            yield(item.optString("urlPre"))
            yield(item.optString("url"))
            item.optJSONArray("infoList")?.let { infos ->
                for (j in 0 until infos.length()) {
                    infos.optJSONObject(j)?.let { info ->
                        yield(info.optString("url"))
                        yield(info.optString("urlDefault"))
                        yield(info.optString("urlPre"))
                    }
                }
            }
        }
    }.map { it.trim() }.filter { it.isNotBlank() }

    private fun noteTree(node: Any, depth: Int = 0): Sequence<Any> = sequence {
        yield(node)
        if (depth >= 64) return@sequence
        when (node) {
            is JSONObject -> node.keys().forEach { key -> node.opt(key)?.let { yieldAll(noteTree(it, depth + 1)) } }
            is JSONArray -> for (i in 0 until node.length()) {
                (node.optJSONObject(i) ?: node.optJSONArray(i))?.let { yieldAll(noteTree(it, depth + 1)) }
            }
        }
    }

    fun noteType(note: JSONObject): String = note.optString("type").trim().lowercase(Locale.ROOT)

    fun effectiveTextLength(title: String, body: String): Int =
        whitespace.replace("$title $body", " ").trim().length

    fun hasSubstantialText(title: String, body: String, minChars: Int = 8): Boolean =
        effectiveTextLength(title, body) >= minChars

    fun isVideoPost(note: JSONObject, html: String): Boolean = when (noteType(note)) {
        "normal" -> false
        "video" -> true
        else -> note.optJSONObject("video") != null ||
            ogVideoUrl(html) != null ||
            (htmlVideoMeta.containsMatchIn(html) && noteType(note) != "normal")
    }

    fun ogVideoUrl(html: String): String? = htmlOgVideo.find(html)?.groupValues?.getOrNull(1)?.trim()?.takeIf {
        it.startsWith("http://", true) || it.startsWith("https://", true)
    }

    fun extractVideoCandidates(note: JSONObject, html: String = "", ogVideoUrl: String? = ogVideoUrl(html)): List<String> {
        if (!isVideoPost(note, html)) return emptyList()
        val video = note.optJSONObject("video") ?: JSONObject()
        val ordered = buildList {
            collectStreamCodec(video, "h264", this)
            collectOriginVideoKeys(note, this)
            collectStreamCodec(video, "h265", this)
            scanVideoSubtree(video, this)
            ogVideoUrl?.let { add(it) }
        }
        return dedupeWithProtocolFallback(ordered.mapNotNull(::sanitizeCandidate))
    }

    fun isXhsVideoUrl(raw: String): Boolean {
        if (raw.startsWith("blob:", true) || raw.startsWith("data:", true)) return false
        val uri = webUri(raw) ?: return false
        val scheme = uri.scheme?.lowercase(Locale.ROOT)
        if (scheme !in setOf("http", "https")) return false
        val host = uri.host.orEmpty().lowercase(Locale.ROOT)
        val path = uri.path.orEmpty().lowercase(Locale.ROOT)
        if (blockedImageHosts.any { host.contains(it) || path.contains(it) }) return false
        val ext = path.substringAfterLast('.').substringAfterLast('/')
        if (ext in imageSuffix) return false
        if (!host.contains("xhscdn.com") && !host.contains("xhs.cn")) {
            return path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".mov")
        }
        if (path.endsWith(".mp4") || path.endsWith(".m4v") || path.endsWith(".mov")) return true
        if (path.contains("spectrum") || path.contains("/video/") || path.contains("/stream/")) return true
        return videoHostPrefixes.any { host.startsWith(it) || host.contains(".$it") }
    }

    fun resolveSsr(
        note: JSONObject,
        html: String,
        title: String,
        desc: String,
        images: List<String>,
        ua: String = "mobile",
        resolve: (String) -> String?,
    ): ResolvedMedia {
        val bodyLen = effectiveTextLength(title, desc)
        if (isVideoPost(note, html)) {
            val candidates = extractVideoCandidates(note, html).mapNotNull(resolve)
            DistillTrace.i("xhs_ssr_classify", mapOf(
                "type" to noteType(note).ifBlank { "video" },
                "candidates" to candidates.size, "images" to images.size, "bodyLen" to bodyLen, "ua" to ua,
            ))
            if (candidates.isEmpty()) {
                return ResolvedMedia(
                    ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT,
                    failure = MediaResolveFailure(MediaResolveError.VIDEO_URL, "小红书分享页未返回可用的媒体"),
                )
            }
            return ResolvedMedia(
                ResolvedMediaType.VIDEO, title, desc, coverUrl = images.firstOrNull(),
                video = MediaSource(candidates.first()),
                fallbackVideos = candidates.drop(1).map(::MediaSource),
            )
        }
        val type = noteType(note)
        DistillTrace.i("xhs_ssr_classify", mapOf(
            "type" to type.ifBlank { "unknown" },
            "candidates" to 0, "images" to images.size, "bodyLen" to bodyLen, "ua" to ua,
        ))
        if (type.isEmpty()) {
            return ResolvedMedia(
                ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT,
                failure = MediaResolveFailure(MediaResolveError.SSR_MISSING, "小红书笔记类型未确认，需前台提取"),
            )
        }
        if (images.isNotEmpty() || hasSubstantialText(title, desc)) {
            return ResolvedMedia(
                ResolvedMediaType.IMAGE_POST, title, desc,
                coverUrl = images.firstOrNull(), imageUrls = images,
            )
        }
        return ResolvedMedia(
            ResolvedMediaType.NEEDS_FOREGROUND_EXTRACT,
            failure = MediaResolveFailure(MediaResolveError.VIDEO_URL, "小红书分享页未返回可用的媒体"),
        )
    }

    fun resolveDirectNote(
        platform: SocialPlatform,
        direct: DirectMediaPayload,
        sniffed: SniffedMediaResult?,
        bindUrl: (String) -> MediaSource?,
    ): Pair<ResolvedMedia?, String?> {
        if (platform == SocialPlatform.XHS) {
            return when (val xhs = resolveDirectPayload(platform, direct, sniffed, bindUrl)) {
                is DirectPayloadRoute.Media -> xhs.value to null
                is DirectPayloadRoute.Abort -> null to xhs.message
                null -> resolveDefaultDirect(sniffed, direct, bindUrl)
            }
        }
        return if (platform == SocialPlatform.DOUYIN) DouyinDirectExtract.resolve(sniffed, direct, bindUrl)
        else resolveDefaultDirect(sniffed, direct, bindUrl)
    }

    fun downloadCandidates(
        platform: SocialPlatform?,
        active: ResolvedMedia,
        direct: DirectMediaPayload?,
        address: String?,
    ): List<Pair<MediaSource, Boolean>> {
        val bind: (String) -> MediaSource? = { mediaUrl ->
            platform?.let {
                PlatformMediaResolver.capturedMedia(
                    it, mediaUrl, direct?.cookie, direct?.pageUrl ?: address, direct?.captureHeaders.orEmpty(),
                )
            }
        }
        return buildList {
            val videos = if (platform in setOf(SocialPlatform.XHS, SocialPlatform.DOUYIN)) {
                mergeVideoSources(active.video, active.fallbackVideos, direct?.pageExtractJson, bind)
            } else listOfNotNull(active.video)
            videos.forEach { add(it to false) }
            active.audio?.let { add(it to true) }
        }
    }

    private fun resolveDefaultDirect(
        sniffed: SniffedMediaResult?,
        direct: DirectMediaPayload,
        bindUrl: (String) -> MediaSource?,
    ): Pair<ResolvedMedia?, String?> {
        val stream = (sniffed?.videoStreamUrl?.takeIf { PlatformMediaSniffer.isHttpMediaUrl(it) }
            ?: direct.videoUrl)?.let(bindUrl)
        val media = when {
            stream != null -> ResolvedMedia(
                ResolvedMediaType.VIDEO, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(), video = stream,
            )
            sniffed != null && (sniffed.imageUrls.isNotEmpty() || sniffed.title.isNotBlank()) -> ResolvedMedia(
                ResolvedMediaType.IMAGE_POST, sniffed.title, sniffed.description, imageUrls = sniffed.imageUrls,
            )
            else -> direct.videoUrl?.let(bindUrl)?.let { ResolvedMedia(ResolvedMediaType.VIDEO, video = it) }
        }
        return media to null
    }

    private fun resolveDirectPayload(
        platform: SocialPlatform,
        direct: DirectMediaPayload,
        sniffed: SniffedMediaResult?,
        bindUrl: (String) -> MediaSource?,
    ): DirectPayloadRoute? {
        val isVideoPost = direct.pageExtractJson?.let { payload ->
            runCatching {
                when (JSONObject(payload).optString("noteType").lowercase()) {
                    "normal" -> false
                    "video" -> true
                    else -> JSONObject(payload).optBoolean("isVideoPost")
                }
            }.getOrDefault(false)
        } ?: false
        val videoSources = mergeVideoSources(null, emptyList(), direct.pageExtractJson, bindUrl)
        val stream = videoSources.firstOrNull() ?: (sniffed?.videoStreamUrl?.takeIf {
            PlatformMediaSniffer.isHttpMediaUrl(it)
        } ?: direct.videoUrl)?.let(bindUrl)
        return when {
            stream != null -> DirectPayloadRoute.Media(
                ResolvedMedia(
                    ResolvedMediaType.VIDEO, sniffed?.title.orEmpty(), sniffed?.description.orEmpty(),
                    video = stream, fallbackVideos = videoSources.filter { it.url != stream.url },
                ),
            )
            isVideoPost -> DirectPayloadRoute.Abort(
                "检测到小红书视频，未捕获到可下载视频流，请点『页面提取』轻点播放视频，或保存后从相册导入",
            )
            sniffed != null && (sniffed.imageUrls.isNotEmpty() || hasSubstantialText(sniffed.title, sniffed.description)) ->
                DirectPayloadRoute.Media(
                    ResolvedMedia(
                        ResolvedMediaType.IMAGE_POST, sniffed.title, sniffed.description, imageUrls = sniffed.imageUrls,
                    ),
                )
            else -> null
        }
    }

    fun logDownloadTry(trackUrl: String, idx: Int, ok: Boolean, status: String?) {
        DistillTrace.i("xhs_download_try", mapOf(
            "idx" to idx, "host" to webUri(trackUrl)?.host.orEmpty(), "ok" to ok, "status" to status,
        ))
    }

    fun mergeVideoSources(
        video: MediaSource?,
        fallbackVideos: List<MediaSource>,
        pageExtractJson: String?,
        bind: (String) -> MediaSource?,
    ): List<MediaSource> = buildList {
        val rawUrls = linkedSetOf<String>()
        pageExtractJson?.let { json ->
            runCatching {
                val root = JSONObject(json)
                root.optString("videoStreamUrl").takeIf { it.isNotBlank() }?.let(rawUrls::add)
                root.optJSONArray("videoStreamUrls")?.let { arr ->
                    for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(rawUrls::add)
                }
            }
        }
        video?.url?.let(rawUrls::add)
        val bound = rawUrls.mapNotNull(bind)
        video?.let { primary ->
            add(primary)
            bound.filter { it.url != primary.url }.forEach(::add)
        } ?: bound.forEach(::add)
        fallbackVideos.filter { candidate -> none { it.url == candidate.url } }.forEach(::add)
    }

    private fun collectOriginVideoKeys(note: JSONObject, out: MutableList<String>) {
        fun walk(node: Any?, depth: Int) {
            if (node == null || depth > 20) return
            when (node) {
                is JSONObject -> {
                    node.optJSONObject("consumer")?.optString("originVideoKey")?.let { key ->
                        val trimmed = key.trim().trimStart('/')
                        if (trimmed.isNotBlank() && "://" !in trimmed) out += "https://sns-video-bd.xhscdn.com/$trimmed"
                    }
                    node.keys().forEach { key -> walk(node.opt(key), depth + 1) }
                }
                is JSONArray -> for (i in 0 until node.length()) {
                    val child = node.optJSONObject(i) ?: node.optJSONArray(i)
                    if (child != null) walk(child, depth + 1)
                }
            }
        }
        walk(note, 0)
    }

    private fun collectStreamCodec(video: JSONObject, codec: String, out: MutableList<String>) {
        val stream = video.optJSONObject("media")?.optJSONObject("stream") ?: return
        val entries = stream.optJSONArray(codec)?.let { arr ->
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }.orEmpty()
        for (entry in entries) {
            entry.optString("masterUrl").takeIf { it.isNotBlank() }?.let(out::add)
            entry.optJSONArray("backupUrls")?.let { backups ->
                for (i in 0 until backups.length()) backups.optString(i).takeIf { it.isNotBlank() }?.let(out::add)
            }
        }
    }

    private fun scanVideoSubtree(video: JSONObject, out: MutableList<String>) {
        fun walk(node: Any, depth: Int) {
            if (depth > 24) return
            when (node) {
                is JSONObject -> {
                    node.optString("masterUrl").takeIf { it.isNotBlank() }?.let(out::add)
                    node.optJSONArray("backupUrls")?.let { arr ->
                        for (i in 0 until arr.length()) arr.optString(i).takeIf { it.isNotBlank() }?.let(out::add)
                    }
                    node.keys().forEach { key -> node.opt(key)?.let { walk(it, depth + 1) } }
                }
                is JSONArray -> for (i in 0 until node.length()) {
                    val child = node.optJSONObject(i) ?: node.optJSONArray(i)
                    if (child != null) walk(child, depth + 1)
                }
            }
        }
        walk(video, 0)
    }

    private fun sanitizeCandidate(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.startsWith("blob:", true) || trimmed.startsWith("data:", true)) return null
        if (!trimmed.startsWith("http://", true) && !trimmed.startsWith("https://", true)) return null
        if (!isXhsVideoUrl(trimmed)) return null
        return trimmed
    }

    private fun dedupeWithProtocolFallback(urls: List<String>): List<String> {
        val seen = linkedSetOf<String>()
        val out = mutableListOf<String>()
        for (raw in urls) {
            val https = if (raw.startsWith("http://", true) && "xhscdn.com" in raw.lowercase(Locale.ROOT)) {
                "https://${raw.substring(7)}"
            } else null
            if (https != null && https !in seen) {
                seen += https
                out += https
            }
            if (raw !in seen) {
                seen += raw
                out += raw
            }
        }
        return out
    }
}