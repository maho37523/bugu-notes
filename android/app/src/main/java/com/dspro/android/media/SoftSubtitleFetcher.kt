package com.dspro.android.media

import com.dspro.android.domain.media.MediaSource
import com.dspro.android.domain.media.SoftTranscriptFailureCode
import com.dspro.android.domain.media.SoftTranscriptResult
import com.dspro.android.media.DistillTrace
import com.dspro.android.media.asr.SenseVoiceTextCleaner
import com.dspro.android.domain.media.TranscriptProvider
import com.dspro.android.network.LinkMetaExtractor
import com.dspro.android.network.MOBILE_UA
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.hostWithin
import com.dspro.android.network.webUri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONObject
import java.io.IOException
import java.io.StringReader
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URI
import java.net.UnknownHostException
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

internal const val SOFT_SUBTITLE_BYTES = 8 * 1024 * 1024

internal class SoftSubtitleFetcher(private val http: HttpRedirectClient = HttpRedirectClient()) : TranscriptProvider {
    override suspend fun fetch(url: String): SoftTranscriptResult {
        val uri = webUri(url)?.takeIf(::isYouTube) ?: return SoftTranscriptResult()
        return youtube(uri)
    }

    private suspend fun read(
        uri: URI,
        limit: Int = 1024 * 1024,
        userAgent: String = MOBILE_UA,
        extraHeaders: Map<String, String> = emptyMap(),
    ) = http.read(
        uri,
        mapOf("User-Agent" to userAgent) + extraHeaders,
        ::isYouTube,
        limit,
        connectTimeoutMs = METADATA_CONNECT_MS,
        readTimeoutMs = METADATA_READ_MS,
    ).body.orEmpty()

    private suspend fun youtube(uri: URI): SoftTranscriptResult {
        val pageUrl = if (uri.hostWithin("youtu.be")) {
            val id = uri.path.removePrefix("/").takeIf(::isYouTubeId)
                ?: return fail(SoftTranscriptFailureCode.NO_SUBTITLE_OR_STREAM, "无效 YouTube 链接")
            URI("https://www.youtube.com/watch?v=$id")
        } else uri.https()
        val videoId = videoIdFrom(pageUrl)
            ?: return fail(SoftTranscriptFailureCode.NO_SUBTITLE_OR_STREAM, "无法解析视频 ID")
        val bootstrap = bootstrapWatch(pageUrl)
        var lastFailure: SoftTranscriptResult? = null
        for (client in INNERTUBE_CLIENTS) {
            val fromClient = innerTubeAttempt(videoId, client, bootstrap)
            when {
                fromClient?.hasMediaOrTranscript() == true -> {
                    DistillTrace.i(
                        "yt_client_ok",
                        mapOf(
                            "client" to client.apiName,
                            "subs" to fromClient.transcript.length,
                            "streams" to listOfNotNull(fromClient.audio, fromClient.video).size,
                        ),
                    )
                    return fromClient
                }
                fromClient?.failureCode != null -> {
                    if (fromClient.failureCode == SoftTranscriptFailureCode.BOT_CHECK ||
                        fromClient.failureCode == SoftTranscriptFailureCode.UNPLAYABLE) {
                        return fromClient
                    }
                    lastFailure = fromClient
                }
            }
        }
        val htmlResult = enrichPageMeta(pageUrl, bootstrap, htmlFallback(pageUrl, lastFailure, bootstrap))
        if (htmlResult.hasMediaOrTranscript()) {
            DistillTrace.i("yt_html_ok", mapOf("streams" to listOfNotNull(htmlResult.audio, htmlResult.video).size))
            return htmlResult
        }
        if (htmlResult.title.isNotBlank() || htmlResult.pageText.isNotBlank()) return htmlResult
        val result = htmlResult.failureCode?.let { htmlResult }
            ?: lastFailure
            ?: fail(SoftTranscriptFailureCode.NO_SUBTITLE_OR_STREAM, "无可用字幕且无法获取音视频流")
        DistillTrace.w("yt_fail", mapOf("code" to result.failureCode?.name, "reason" to result.failureReason))
        return result
    }

    private suspend fun enrichPageMeta(
        pageUrl: URI,
        bootstrap: YouTubeWatchBootstrap?,
        result: SoftTranscriptResult,
    ): SoftTranscriptResult {
        if (result.title.isNotBlank() && result.pageText.isNotBlank()) return result
        if (bootstrap != null) {
            return result.copy(
                title = result.title.ifBlank { bootstrap.pageTitle },
                pageText = result.pageText.ifBlank { bootstrap.pageText },
            )
        }
        return try {
            val html = read(pageUrl, 512 * 1024, extraHeaders = mapOf("Cookie" to CONSENT_COOKIE))
            val (title, text) = LinkMetaExtractor.parse(html)
            result.copy(
                title = result.title.ifBlank { title },
                pageText = result.pageText.ifBlank { text },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            result
        }
    }

    private suspend fun bootstrapWatch(pageUrl: URI): YouTubeWatchBootstrap? = try {
        val html = read(
            pageUrl,
            limit = 3 * 1024 * 1024,
            extraHeaders = mapOf("Cookie" to CONSENT_COOKIE),
        )
        val (title, text) = LinkMetaExtractor.parse(html)
        YouTubeWatchBootstrap(
            apiKey = extractEmbeddedValue(html, INNERTUBE_API_KEY_PATTERN),
            visitorData = extractEmbeddedValue(html, VISITOR_DATA_PATTERN),
            pageTitle = title,
            pageText = text,
            embeddedPlayer = playerResponse(html),
        )
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        null
    }

    private suspend fun innerTubeAttempt(
        videoId: String,
        client: InnerTubeClient,
        bootstrap: YouTubeWatchBootstrap?,
    ): SoftTranscriptResult? {
        val player = try {
            fetchInnerTubePlayer(videoId, client, bootstrap)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            return networkFailure(error)
        } ?: return null
        DistillTrace.i(
            "yt_playability",
            mapOf(
                "client" to client.apiName,
                "status" to player.optJSONObject("playabilityStatus")?.text("status").orEmpty(),
            ),
        )
        val status = player.optJSONObject("playabilityStatus")?.text("status").orEmpty()
        val reason = player.optJSONObject("playabilityStatus")?.text("reason").orEmpty()
        val combined = "$status $reason"
        when {
            status == "LOGIN_REQUIRED" || looksLikeBotCheck(combined) ->
                return fail(SoftTranscriptFailureCode.BOT_CHECK, reason.ifBlank { status })
            status == "UNPLAYABLE" ->
                return fail(SoftTranscriptFailureCode.UNPLAYABLE, reason.ifBlank { status })
            status == "ERROR" -> return null
        }
        if (status.isNotBlank() && status != "OK" && !player.has("streamingData") && !player.has("captions")) {
            return fail(SoftTranscriptFailureCode.UNPLAYABLE, reason.ifBlank { status })
        }
        return buildFromPlayer(player, client)
    }

    private suspend fun fetchInnerTubePlayer(
        videoId: String,
        client: InnerTubeClient,
        bootstrap: YouTubeWatchBootstrap?,
    ): JSONObject? {
        val apiKey = bootstrap?.apiKey?.takeIf { it.isNotBlank() }
        val endpoint = if (apiKey != null) {
            "$INNERTUBE_PLAYER?key=$apiKey&prettyPrint=false"
        } else {
            "$INNERTUBE_PLAYER?prettyPrint=false"
        }
        val uri = URI(endpoint)
        val clientJson = JSONObject()
            .put("clientName", client.apiName)
            .put("clientVersion", client.version)
            .put("hl", "zh-CN")
            .put("gl", "US")
            .put("deviceMake", client.deviceMake)
            .put("deviceModel", client.deviceModel)
            .put("osName", client.osName)
            .put("osVersion", client.osVersion)
        client.androidSdkVersion?.let { clientJson.put("androidSdkVersion", it) }
        val body = JSONObject()
            .put("context", JSONObject().put("client", clientJson))
            .put("videoId", videoId)
            .put("contentCheckOk", true)
            .put("racyCheckOk", true)
            .toString()
        val headers = buildMap {
            put("User-Agent", client.userAgent)
            put("Content-Type", "application/json")
            put("X-YouTube-Client-Name", client.clientNameHeader)
            put("X-YouTube-Client-Version", client.version)
            put("Origin", "https://www.youtube.com")
            bootstrap?.visitorData?.takeIf { it.isNotBlank() }?.let { put("X-Goog-Visitor-Id", it) }
        }
        val response = http.post(uri, headers, body, ::isYouTube, 4 * 1024 * 1024, METADATA_CONNECT_MS, METADATA_READ_MS)
        when (response.status) {
            in 200..299 -> {
                DistillTrace.i(
                    "yt_client_http",
                    mapOf("client" to client.apiName, "status" to response.status),
                )
                return runCatching { JSONObject(response.body.orEmpty()) }.getOrNull()
            }
            else -> {
                val message = parseInnerTubeErrorMessage(response.body.orEmpty())
                DistillTrace.w(
                    "yt_client_http",
                    mapOf(
                        "client" to client.apiName,
                        "status" to response.status,
                        "message" to message,
                    ),
                )
                if (response.status in setOf(403, 429)) throw IOException("HTTP ${response.status}")
                return null
            }
        }
    }

    private suspend fun htmlFallback(
        pageUrl: URI,
        prior: SoftTranscriptResult?,
        bootstrap: YouTubeWatchBootstrap?,
    ): SoftTranscriptResult {
        bootstrap?.embeddedPlayer?.let { player ->
            val built = buildFromPlayer(player, HtmlClient)
            return built.copy(
                title = built.title.ifBlank { bootstrap.pageTitle },
                pageText = built.pageText.ifBlank { bootstrap.pageText },
            )
        }
        return try {
            val html = read(
                pageUrl,
                limit = 3 * 1024 * 1024,
                extraHeaders = mapOf("Cookie" to CONSENT_COOKIE),
            )
            val (pageTitle, pageText) = LinkMetaExtractor.parse(html)
            val player = playerResponse(html) ?: return prior?.copy(
                title = prior.title.ifBlank { pageTitle },
                pageText = prior.pageText.ifBlank { pageText },
            ) ?: SoftTranscriptResult(title = pageTitle, pageText = pageText)
            val built = buildFromPlayer(player, HtmlClient)
            built.copy(
                title = built.title.ifBlank { pageTitle },
                pageText = built.pageText.ifBlank { pageText },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            currentCoroutineContext().ensureActive()
            networkFailure(error) ?: prior ?: SoftTranscriptResult()
        }
    }

    private suspend fun buildFromPlayer(player: JSONObject, client: StreamClient): SoftTranscriptResult {
        val info = player.optJSONObject("videoDetails")
        val pageTitle = info?.text("title").orEmpty()
        val pageText = info?.text("shortDescription").orEmpty()
        val cover = info?.optJSONObject("thumbnail")?.optJSONArray("thumbnails").objects().lastOrNull()
            ?.text("url")?.let(::webUri)?.takeIf { it.hostWithin("ytimg.com") }?.https()?.toASCIIString()
        val anchor = SoftTranscriptResult(
            title = pageTitle,
            pageText = pageText,
            coverUrl = cover,
        )
        val tracks = player.optJSONObject("captions")?.optJSONObject("playerCaptionsTracklistRenderer")
            ?.optJSONArray("captionTracks").objects()
        val ranked = youtubeTracks(tracks).take(5)
        DistillTrace.i("yt_captions", mapOf("tracks" to tracks.size, "trying" to ranked.size))
        for (track in ranked) {
            val lang = track.text("languageCode")
            val rawUrl = track.text("baseUrl")
            val cleaned = cleanCaptionUrl(rawUrl)
            val address = webUri(cleaned)?.takeIf { it.scheme == "https" && isYouTube(it) } ?: continue
            val text = try {
                parseYouTubeCaptions(
                    read(address, SOFT_SUBTITLE_BYTES, client.userAgent),
                    timestamps = true,
                    duration = (info?.text("lengthSeconds")?.toLongOrNull() ?: 0L) * 1000,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                DistillTrace.w(
                    "yt_captions",
                    mapOf("lang" to lang, "error" to error.javaClass.simpleName),
                )
                ""
            }
            DistillTrace.i("yt_captions", mapOf("lang" to lang, "chars" to text.length))
            if (text.isNotBlank()) return anchor.copy(transcript = text)
        }
        val streaming = player.optJSONObject("streamingData")
        val audio = media(streaming?.optJSONArray("adaptiveFormats").objects(), "audio/mp4", client)
        val video = media(streaming?.optJSONArray("adaptiveFormats").objects(), "video/mp4", client)
            ?: media(streaming?.optJSONArray("formats").objects(), "video/mp4", client)
        if (audio != null || video != null) return anchor.copy(audio = audio, video = video)
        return anchor.copy(
            failureCode = SoftTranscriptFailureCode.NO_SUBTITLE_OR_STREAM,
            failureReason = "无字幕且未找到可下载的音视频直链",
        )
    }

    private fun media(formats: List<JSONObject>, mime: String, client: StreamClient): MediaSource? = formats.asSequence()
        .filter { it.text("mimeType").startsWith(mime) }
        .filter { it.text("url").isNotBlank() }
        .sortedBy { it.optInt("bitrate", Int.MAX_VALUE) }
        .mapNotNull { format ->
            webUri(format.text("url"))?.takeIf { uri -> uri.scheme == "https" && uri.hostWithin("googlevideo.com") }
                ?.let { MediaSource(it.toASCIIString(), mapOf("User-Agent" to client.userAgent)) }
        }.firstOrNull()

    private fun fail(code: SoftTranscriptFailureCode, reason: String) =
        SoftTranscriptResult(failureCode = code, failureReason = reason)

    private fun networkFailure(error: Exception): SoftTranscriptResult? = when (error) {
        is SocketTimeoutException, is UnknownHostException, is ConnectException, is SocketException ->
            fail(SoftTranscriptFailureCode.NETWORK_ERROR, error.message ?: error.javaClass.simpleName)
        is IOException -> when {
            error.message?.contains("HTTP 403") == true || error.message?.contains("HTTP 429") == true ->
                fail(SoftTranscriptFailureCode.BOT_CHECK, error.message.orEmpty())
            else -> fail(SoftTranscriptFailureCode.NETWORK_ERROR, error.message ?: error.javaClass.simpleName)
        }
        else -> null
    }

    private fun looksLikeBotCheck(text: String): Boolean {
        val lower = text.lowercase()
        return "bot" in lower || "sign in" in lower
    }

    private fun videoIdFrom(uri: URI): String? {
        if (uri.hostWithin("youtu.be")) return uri.path.removePrefix("/").takeIf(::isYouTubeId)
        return uri.query?.split('&')?.firstOrNull { it.startsWith("v=") }?.removePrefix("v=")?.takeIf(::isYouTubeId)
    }

    private fun URI.https() = URI(toASCIIString().replaceFirst(Regex("^https?:", RegexOption.IGNORE_CASE), "https:"))

    private data class YouTubeWatchBootstrap(
        val apiKey: String?,
        val visitorData: String?,
        val pageTitle: String,
        val pageText: String,
        val embeddedPlayer: JSONObject?,
    )

    private data class InnerTubeClient(
        val apiName: String,
        val version: String,
        val clientNameHeader: String,
        val deviceMake: String,
        val deviceModel: String,
        val osName: String,
        val osVersion: String,
        val androidSdkVersion: Int? = null,
        override val userAgent: String,
    ) : StreamClient

    private interface StreamClient {
        val userAgent: String
    }

    companion object {
        private const val INNERTUBE_PLAYER = "https://www.youtube.com/youtubei/v1/player"
        private const val METADATA_CONNECT_MS = 6_000
        private const val METADATA_READ_MS = 10_000
        private const val CONSENT_COOKIE =
            "CONSENT=PENDING+987; SOCS=CAESHAgBEhJnd3NfMjAyMzA4MTAtMF9SQzIaAmVuIAEaBgiAo_CmBg"

        private val INNERTUBE_CLIENTS = listOf(
            InnerTubeClient(
                apiName = "ANDROID_VR",
                version = "1.71.26",
                clientNameHeader = "28",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                osName = "Android",
                osVersion = "12L",
                androidSdkVersion = 32,
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.71.26 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            ),
            InnerTubeClient(
                apiName = "ANDROID",
                version = "20.10.38",
                clientNameHeader = "3",
                deviceMake = "Google",
                deviceModel = "Pixel 8",
                osName = "Android",
                osVersion = "14",
                androidSdkVersion = 34,
                userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
            ),
            InnerTubeClient(
                apiName = "IOS",
                version = "20.10.4",
                clientNameHeader = "5",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.2.22D82",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X)",
            ),
        )

        private val INNERTUBE_API_KEY_PATTERN = Regex("""\"INNERTUBE_API_KEY\"\s*:\s*\"([^\"]+)\"""")
        private val VISITOR_DATA_PATTERN = Regex("""\"VISITOR_DATA\"\s*:\s*\"([^\"]+)\"""")

        private val HtmlClient = object : StreamClient {
            override val userAgent: String = MOBILE_UA
        }

        private val assignment = Regex("""(?:\bytInitialPlayerResponse\s*|\[["']ytInitialPlayerResponse["']\]\s*)=\s*(\{)""")
        private val blockedXml = Regex("""<!\s*(?:DOCTYPE|ENTITY)""", RegexOption.IGNORE_CASE)
        private val whitespace = Regex("""\s+""")
        private fun isYouTube(uri: URI) = SocialPlatform.YOUTUBE.acceptsPage(uri)
        private fun isYouTubeId(value: String) = value.matches(Regex("[a-zA-Z0-9_-]{11}"))

        internal fun extractEmbeddedValue(html: String, pattern: Regex): String? =
            pattern.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }

        internal fun cleanCaptionUrl(url: String): String = url
            .replace("&fmt=srv3", "")
            .replace("?fmt=srv3&", "?")
            .replace("?fmt=srv3", "")

        internal fun parseInnerTubeErrorMessage(body: String): String {
            val raw = runCatching {
                JSONObject(body).optJSONObject("error")?.text("message")
            }.getOrNull().orEmpty().ifBlank {
                body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
            }
            return raw.take(160).replace(Regex("AIza[0-9A-Za-z_-]{10,}"), "[key]")
        }

        internal fun youtubeTracks(tracks: List<JSONObject>): List<JSONObject> =
            tracks.sortedWith(compareBy<JSONObject> {
                when (it.text("languageCode").lowercase()) {
                    "zh-hans", "zh-cn", "zh-sg" -> 0
                    "zh-hant", "zh-tw", "zh-hk" -> 1
                    "zh" -> 2
                    "en" -> 3
                    else -> if (it.text("languageCode").startsWith("en-", ignoreCase = true)) 4 else 5
                }
            }.thenBy { it.text("kind") == "asr" })

        internal fun playerResponse(html: String): JSONObject? {
            for (match in assignment.findAll(html)) {
                val start = match.groups[1]!!.range.first
                var depth = 0
                var quoted = false
                var escaped = false
                for (index in start until html.length) {
                    val char = html[index]
                    if (quoted) {
                        if (escaped) escaped = false
                        else if (char == '\\') escaped = true
                        else if (char == '"') quoted = false
                    } else when (char) {
                        '"' -> quoted = true
                        '{' -> depth++
                        '}' -> if (--depth == 0) {
                            val result = runCatching { JSONObject(html.substring(start, index + 1)) }.getOrNull()
                            if (result?.has("captions") == true || result?.has("videoDetails") == true) return result
                            break
                        }
                    }
                }
            }
            return null
        }

        internal fun parseYouTubeCaptions(raw: String, timestamps: Boolean = false, duration: Long = 0): String {
            val data = raw.trimStart('\uFEFF', ' ', '\n', '\t', '\r')
            if (data.startsWith("{")) {
                val events = JSONObject(data).optJSONArray("events").objects()
                return merge(events.map { event ->
                    Cue(event.optLong("tStartMs"), event.optJSONArray("segs").objects().joinToString("") { it.text("utf8") })
                }, timestamps, duration)
            }
            if (!data.startsWith("<") || blockedXml.containsMatchIn(data)) return ""
            val segments = mutableListOf<Cue>()
            val handler = object : DefaultHandler() {
                var segment: StringBuilder? = null
                var start = 0L
                override fun startElement(uri: String?, localName: String?, qName: String?, attrs: org.xml.sax.Attributes?) {
                    if (qName == "text" || qName == "p") {
                        segment = StringBuilder()
                        start = attrs?.getValue("t")?.toLongOrNull()
                            ?: attrs?.getValue("start")?.toDoubleOrNull()?.let { (it * 1000).toLong() } ?: 0
                    }
                }

                override fun characters(ch: CharArray, start: Int, length: Int) {
                    segment?.append(ch, start, length)
                }

                override fun endElement(uri: String?, localName: String?, qName: String?) {
                    if (qName == "text" || qName == "p") {
                        segment?.let { segments.add(Cue(start, it.toString())) }
                        segment = null
                    }
                }
            }
            return runCatching {
                SAXParserFactory.newInstance().newSAXParser().parse(InputSource(StringReader(data)), handler)
                merge(segments, timestamps, duration)
            }.getOrDefault("")
        }

        internal fun parseBilibiliCaptions(raw: String, timestamps: Boolean = false, duration: Long = 0): String =
            merge(JSONObject(raw).optJSONArray("body").objects().map {
                Cue(((it.opt("from")?.toString()?.toDoubleOrNull() ?: 0.0) * 1000).toLong(), it.text("content"))
            }, timestamps, duration)

        private data class Cue(val start: Long, val text: String)

        private fun merge(cues: List<Cue>, timestamps: Boolean, duration: Long): String {
            val total = maxOf(duration, cues.maxOfOrNull { it.start } ?: 0)
            return cues.mapNotNull { cue ->
                val text = LinkMetaExtractor.decodeEntities(cue.text).replace(whitespace, " ").trim()
                text.takeIf(String::isNotBlank)?.let {
                    if (timestamps) "${SenseVoiceTextCleaner.timestamp(cue.start, total)} $it" else it
                }
            }.joinToString(if (timestamps) "\n" else " ")
        }
    }
}

private fun JSONObject.text(key: String): String = (opt(key) as? String).orEmpty()