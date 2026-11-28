package com.dspro.android.media

import android.os.StatFs

import com.dspro.android.media.asr.isEncryptedAudio
import com.dspro.android.network.LinkMetaExtractor
import com.dspro.android.network.MOBILE_UA
import com.dspro.android.network.hostWithin
import com.dspro.android.network.webUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.StringReader
import java.net.URI
import java.time.ZonedDateTime

internal sealed interface PodcastLink {
    data class Audio(val url: URI, val title: String = "", val referer: URI? = null) : PodcastLink
    data object NeedsPage : PodcastLink
    data object Restricted : PodcastLink
    data object Other : PodcastLink
    data class Failed(val message: String) : PodcastLink
}

internal const val PODCAST_RESTRICTED = "检测到加密或受限播客音频，暂不支持本地解析"

internal class PodcastLinkResolver(
    private val http: HttpRedirectClient = HttpRedirectClient(),
    private val readRss: (String) -> List<RssEpisode> = ::readPodcastRss,
) {
    suspend fun resolve(address: String, captured: String? = null): PodcastLink {
        val uri = webUri(address) ?: return PodcastLink.Other
        val platform = platformTitle(address)
        if (captured != null) {
            val audio = webUri(captured) ?: return PodcastLink.Failed("页面音频链接无效，请重新提取")
            if (platform == null) return PodcastLink.Other
            return if (audio == uri) PodcastLink.Restricted else audio.asAudio(referer = uri)
        }
        if (restricted(uri) && (platform != null || isAudio(uri) || isEncryptedFile(uri))) return PodcastLink.Restricted
        if (isAudio(uri)) return uri.asAudio()
        return try {
            when (platform) {
                XIAOYUZHOU -> {
                    val page = http.read(uri, headers, { it.hostWithin("xiaoyuzhoufm.com") }, DOCUMENT_LIMIT)
                    when {
                        page.status == 401 || page.status == 402 -> PodcastLink.Restricted
                        page.status == 403 -> PodcastLink.NeedsPage
                        page.status != 200 -> PodcastLink.Failed("小宇宙页面读取失败（HTTP ${page.status}）")
                        else -> parseXiaoyuzhou(page.body.orEmpty(), page.uri)
                    }
                }
                APPLE -> apple(uri)
                else -> probe(uri)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            when {
                platform != null -> PodcastLink.NeedsPage
                isFeed(uri, "") -> PodcastLink.Failed("读取播客订阅失败，请检查网络和订阅地址")
                else -> PodcastLink.Other
            }
        }
    }

    private suspend fun apple(uri: URI): PodcastLink {
        val id = appleId.find(uri.path.orEmpty())?.groupValues?.get(1)
            ?: return PodcastLink.Failed("Apple 播客链接缺少节目编号")
        val episode = uri.rawQuery.orEmpty().split('&').firstOrNull { it.startsWith("i=") }?.substringAfter('=')
        if (episode != null && !episode.matches(Regex("[0-9]+"))) return PodcastLink.Failed("Apple 播客单集编号无效")
        val country = uri.path.orEmpty().split('/').getOrNull(1)?.takeIf { it.matches(Regex("[a-z]{2}")) }
        val store = country?.let { "&country=$it" }.orEmpty()
        suspend fun lookup(id: String, fields: String = "") = http.read(
            URI("https://itunes.apple.com/lookup?id=$id$store$fields"), headers,
            { it.host == "itunes.apple.com" && it.scheme == "https" }, DOCUMENT_LIMIT,
        )
        val show = lookup(id)
        if (show.status == 403) return PodcastLink.NeedsPage
        val lookup = show.body.orEmpty()
        val feed = lookupRows(lookup).firstNotNullOfOrNull { webUri(it.string("feedUrl")) }
            ?: return PodcastLink.NeedsPage
        val rss = http.read(feed, headers, ::publicWeb, DOCUMENT_LIMIT)
        if (rss.status == 401 || rss.status == 402) return PodcastLink.Restricted
        if (rss.status != 200) return PodcastLink.NeedsPage
        val episodes = readRss(rss.body.orEmpty())
        val first = selectAppleEpisode(episodes, episode, lookup)
        val item = first ?: episode?.let {
            val details = lookup(it, "&entity=podcastEpisode")
            selectAppleEpisode(episodes, it, details.body.orEmpty())
                ?: selectAppleEpisode(episodes, it, lookup(id, "&entity=podcastEpisode&limit=200").body.orEmpty())
        }
        return item?.asAudio(rss.uri) ?: PodcastLink.NeedsPage
    }

    private suspend fun probe(uri: URI): PodcastLink = http.get(uri, headers, ::publicWeb) { response, target, status ->
        val mime = response.contentType.orEmpty()
        when {
            restricted(target) && (isAudio(target, mime) || isEncryptedFile(target)) -> PodcastLink.Restricted
            status in setOf(401, 402, 403) && (isAudio(target, mime) || isFeed(target, mime)) -> PodcastLink.Restricted
            status !in 200..299 -> null
            isAudio(target, mime) -> target.asAudio()
            isFeed(target, mime) -> {
                val items = response.inputStream.use { readRss(it.readDistillBytes(DOCUMENT_LIMIT).toString(Charsets.UTF_8)) }
                items.firstOrNull()?.asAudio(target)
                    ?: if (target.path.endsWith(".xml") || mime.contains("rss", true))
                        PodcastLink.Failed("播客订阅中未找到音频") else PodcastLink.Other
            }
            else -> null
        }
    }.body ?: PodcastLink.Other

    suspend fun download(
        audio: PodcastLink.Audio, directory: File, progress: (Int?) -> Unit,
    ): File {
        require(directory.isDirectory || directory.mkdirs() || directory.isDirectory) { "无法创建播客下载目录" }
        val available = StatFs(directory.absolutePath).availableBytes
        check(available >= MIN_DISK_BYTES) { "下载播客音频至少需要 300 MB 可用空间" }
        val extension = audio.url.path.substringAfterLast('.', "").lowercase().takeIf { it in audioExtensions }.orEmpty()
        val file = File.createTempFile("podcast-", if (extension.isEmpty()) ".audio" else ".$extension", directory)
        var complete = false
        try {
            progress(null)
            val requestHeaders = headers + (audio.referer?.let { mapOf("Referer" to it.resolve("/").toASCIIString()) } ?: emptyMap())
            http.get(audio.url, requestHeaders, { webUri(it.toASCIIString()) != null }, stopAt = ::restricted) { response, target, status ->
                if (status in setOf(401, 402, 403) || restricted(target)) throw PodcastDownloadException(PODCAST_RESTRICTED)
                if (status != 200) throw PodcastDownloadException("播客音频下载失败（HTTP $status）")
                val type = response.contentType.orEmpty().substringBefore(';').trim().lowercase()
                if (type == "text/html" || "mpegurl" in type || type == "application/dash+xml") {
                    throw PodcastDownloadException(PODCAST_RESTRICTED)
                }
                downloadMediaBody(response, file, available - 32_000_000L, legacyPercent = progress, availableBytes = available)
                if (isEncryptedAudio(file)) throw PodcastDownloadException(PODCAST_RESTRICTED)
            }.also { if (restricted(it.uri)) throw PodcastDownloadException(PODCAST_RESTRICTED) }
            complete = true
            return file
        } finally {
            if (!complete) file.delete()
        }
    }

    companion object {
        private const val DOCUMENT_LIMIT = 8 * 1024 * 1024
        private const val MIN_DISK_BYTES = 300_000_000L
        private const val XIAOYUZHOU = "小宇宙"
        private const val APPLE = "Apple 播客"
        private val headers = mapOf("User-Agent" to MOBILE_UA, "Accept-Encoding" to "identity")
        private val appleId = Regex("/id([0-9]+)(?:/|$)")
        private val audioExtensions = setOf("mp3", "m4a", "wav", "aac", "ogg", "flac", "opus")
        private val reservedAudio = Regex("""(?:^|[/_.-])(?:preview|trial|audiopreview|audio-preview)(?:[/_.-]|$)""", RegexOption.IGNORE_CASE)
        private val scripts = Regex("""<script\b([^>]*)>(.*?)</script\s*>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        private val meta = Regex("""<meta\b([^>]*)>""", RegexOption.IGNORE_CASE)
        private val attributes = Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]+))""")
        private val restrictedMarker = Regex("付费试听|购买后收听|订阅后收听|登录后收听|subscribers only|subscription required", RegexOption.IGNORE_CASE)

        fun platformTitle(address: String): String? {
            val uri = webUri(address) ?: return null
            return when {
                uri.hostWithin("xiaoyuzhoufm.com") && uri.path.startsWith("/episode/") -> XIAOYUZHOU
                uri.hostWithin("podcasts.apple.com") -> APPLE
                else -> null
            }
        }

        fun isAudio(uri: URI, mime: String = "") =
            mime.trim().startsWith("audio/", true) || uri.path.orEmpty().substringAfterLast('.', "").lowercase() in audioExtensions

        private fun isFeed(uri: URI, mime: String) = mime.substringBefore(';').trim().lowercase() in
            setOf("application/rss+xml", "application/xml", "text/xml") ||
            uri.path.orEmpty().substringAfterLast('.', "").lowercase() in setOf("rss", "xml")

        private fun isEncryptedFile(uri: URI) = uri.path.orEmpty().substringAfterLast('.', "").lowercase() in
            setOf("xm", "qmc", "qmc0", "qmc2", "qmc3", "qmcflac", "qmcogg", "m4p")

        fun restricted(uri: URI): Boolean {
            val path = uri.path.orEmpty().lowercase()
            return isEncryptedFile(uri) || path.substringAfterLast('.', "") in setOf("m3u8", "mpd") ||
                reservedAudio.containsMatchIn(path) ||
                uri.rawQuery.orEmpty().split('&').any { it.lowercase() in setOf("preview=true", "trial=true", "drm=true") }
        }

        fun parseXiaoyuzhou(html: String, page: URI): PodcastLink {
            val next = scripts.findAll(html).firstOrNull { attrs(it.groupValues[1])["id"] == "__NEXT_DATA__" }
                ?.groupValues?.get(2)?.let { runCatching { JSONObject(it) }.getOrNull() }
            val props = next?.optJSONObject("props")?.optJSONObject("pageProps")
            val episode = props?.optJSONObject("episode") ?: props?.optJSONObject("data")?.optJSONObject("episode") ?: props
            val enclosure = episode?.optJSONObject("enclosure")?.string("url").orEmpty()
            val media = episode?.optJSONObject("media")?.optJSONObject("source")?.string("url").orEmpty()
            val metadata = meta.findAll(html).map { attrs(it.groupValues[1]) }.mapNotNull {
                (it["property"] ?: it["name"])?.let { key -> key.lowercase() to it["content"].orEmpty() }
            }.toMap()
            val title = episode?.string("title").orEmpty().ifBlank { metadata["og:title"].orEmpty() }
            val gated = episode?.let {
                listOf("isPaid", "isPremium", "isPreview", "requiresLogin", "isEncrypted").any { flag ->
                    it.opt(flag)?.toString()?.equals("true", ignoreCase = true) == true
                }
            } == true
            val links = listOf(enclosure, media, metadata["og:audio:secure_url"].orEmpty(), metadata["og:audio"].orEmpty())
                .filter(String::isNotBlank).mapNotNull { publicAddress(page, it) }
            if (gated) return PodcastLink.Restricted
            links.firstOrNull { !restricted(it) }?.let { return it.asAudio(title, page) }
            return if (links.isNotEmpty() || restrictedMarker.containsMatchIn(html)) PodcastLink.Restricted else PodcastLink.NeedsPage
        }

        private fun attrs(source: String) = attributes.findAll(source).associate { match ->
            match.groupValues[1].lowercase() to LinkMetaExtractor.decodeEntities(match.groupValues.drop(2).firstOrNull(String::isNotEmpty).orEmpty())
        }

        fun selectAppleEpisode(items: List<RssEpisode>, id: String?, lookup: String): RssEpisode? {
            if (id == null) return items.maxByOrNull { it.published } ?: return null
            items.singleOrNull { item -> item.ids.any { it == id || webUri(it)?.rawQuery.orEmpty().split('&').contains("i=$id") } }?.let { return it }
            val episode = lookupRows(lookup).firstOrNull { it.string("trackId") == id } ?: return null
            val guid = episode.string("episodeGuid")
            if (guid.isNotEmpty()) items.singleOrNull { guid in it.ids }?.let { return it }
            val enclosure = episode.string("episodeUrl")
            if (enclosure.isNotEmpty()) items.singleOrNull { it.enclosure == enclosure }?.let { return it }
            val title = episode.string("trackName")
            if (title.isBlank()) return null
            val matches = items.filter { it.title.trim().equals(title.trim(), true) }
            val date = runCatching { java.time.Instant.parse(episode.string("releaseDate")).epochSecond }.getOrNull()
            return matches.singleOrNull() ?: matches.singleOrNull { it.published == date }
        }

        private fun lookupRows(raw: String) = runCatching { JSONObject(raw).optJSONArray("results").objects() }.getOrDefault(emptyList())
        private fun JSONObject.string(key: String) = opt(key)?.takeUnless { it == JSONObject.NULL }?.toString().orEmpty()
    }
}

internal class PodcastDownloadException(message: String) : java.io.IOException(message)

internal data class RssEpisode(val enclosure: String, val title: String, val ids: Set<String>, val published: Long, val gated: Boolean) {
    fun asAudio(base: URI): PodcastLink {
        if (gated) return PodcastLink.Restricted
        return publicAddress(base, enclosure)?.asAudio(title) ?: PodcastLink.Failed("播客订阅中未找到有效音频")
    }
}

internal data class PodcastXmlEvent(
    val name: String, val depth: Int, val open: Boolean, val value: String = "", val enclosure: String = "",
)

private fun readPodcastRss(document: String): List<RssEpisode> {
    require(!Regex("""<!\s*(DOCTYPE|ENTITY)""", RegexOption.IGNORE_CASE).containsMatchIn(document))
    val parser = XmlPullParserFactory.newInstance().apply { isNamespaceAware = true }.newPullParser()
    parser.setInput(StringReader(document))
    return podcastEpisodes(sequence {
        val text = StringBuilder()
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    text.clear()
                    yield(PodcastXmlEvent(parser.name, parser.depth, true, enclosure = parser.getAttributeValue(null, "url").orEmpty()))
                }
                XmlPullParser.TEXT, XmlPullParser.CDSECT -> text.append(parser.text)
                XmlPullParser.END_TAG -> {
                    yield(PodcastXmlEvent(parser.name, parser.depth, false, text.toString().trim()))
                    text.clear()
                }
            }
            parser.next()
        }
    })
}

internal fun podcastEpisodes(events: Sequence<PodcastXmlEvent>): List<RssEpisode> = buildList {
    var itemDepth = -1
    var fields = mutableMapOf<String, String>()
    var enclosure = ""
    for (event in events) {
        val name = event.name.lowercase()
        if (event.open && name == "item" && itemDepth < 0) {
            itemDepth = event.depth
            fields = mutableMapOf()
            enclosure = ""
        } else if (itemDepth > 0 && event.depth == itemDepth + 1) {
            if (event.open && name == "enclosure" && enclosure.isEmpty()) enclosure = event.enclosure
            if (!event.open) fields.putIfAbsent(name, event.value)
        } else if (!event.open && name == "item" && itemDepth == event.depth) {
            val gated = listOf("ispaid", "ispreview", "isencrypted", "requireslogin").any { fields[it].equals("true", true) }
            if (enclosure.isNotBlank() || gated) add(RssEpisode(enclosure, fields["title"].orEmpty(),
                listOfNotNull(fields["guid"], fields["id"], fields["episodeid"], fields["trackid"], fields["link"]).toSet(),
                runCatching { ZonedDateTime.parse(fields["pubdate"], java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
                    .toEpochSecond() }.getOrDefault(Long.MIN_VALUE), gated))
            itemDepth = -1
        }
    }
}

private fun URI.asAudio(title: String = "", referer: URI? = null): PodcastLink =
    if (PodcastLinkResolver.restricted(this)) PodcastLink.Restricted else PodcastLink.Audio(this, title, referer)

private fun publicAddress(base: URI, raw: String) = raw.takeIf(String::isNotBlank)?.let {
    runCatching { base.resolve(it).toASCIIString() }.getOrNull()?.let(::webUri)
}
private fun publicWeb(uri: URI) = webUri(uri.toASCIIString()) != null && !PodcastLinkResolver.restricted(uri)
