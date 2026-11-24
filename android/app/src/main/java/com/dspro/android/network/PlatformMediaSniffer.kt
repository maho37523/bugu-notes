package com.dspro.android.network

import com.dspro.android.media.PlatformMediaResolver
import com.dspro.android.media.objects
import org.json.JSONArray
import org.json.JSONObject

internal data class CapturedMediaRequest(val url: String, val headers: Map<String, String>)

internal data class XhsPageSnapshot(val isVideoPost: Boolean, val videoStreamUrl: String?, val hasImageOrDescription: Boolean)

internal object PlatformMediaSniffer {
    const val XHS_PAGE_SNAPSHOT_JS = """(function(){var wall=/登录后查看|请登录|验证码|滑动拼图|滑块|滑块验证|拖动验证|安全验证|请完成验证|captcha|verify|secsdk|baxia|passport/;var wallText=(document.body&&document.body.innerText||'').slice(0,8000);var hitLoginWall=wall.test(wallText);var videoEl=document.querySelector('video');var domVideo=videoEl?(videoEl.currentSrc||videoEl.src||''):'';var ogVideo=!!document.querySelector('meta[property="og:video"],meta[property^="og:video:"]');var title=(document.querySelector('meta[property="og:title"]')||{}).content||document.title||'';var description=(document.querySelector('meta[name="description"]')||{}).content||'';var body='';var images=[];var isVideoPost=ogVideo||!!videoEl;function ok(u){return u&&(u.indexOf('http://')===0||u.indexOf('https://')===0);}function pushCodec(arr,out){if(!arr) return;var i=0;for(;i<arr.length;i++){var it=arr[i]||{};if(it.masterUrl) out.push(it.masterUrl);var bk=it.backupUrls||[];for(var j=0;j<bk.length;j++) out.push(bk[j]);}}var videoStreamUrl='';try{var state=window.__INITIAL_STATE__;if(state&&state.note&&state.note.noteDetailMap){var ids=Object.keys(state.note.noteDetailMap);if(ids.length){var note=state.note.noteDetailMap[ids[0]].note||{};title=note.title||title;description=note.desc||description;body=note.desc||'';isVideoPost=isVideoPost||note.type==='video'||!!note.video||!!(note.video&&note.video.media);var list=note.imageList||[];for(var k=0;k<list.length;k++){var url=list[k]&&(list[k].urlDefault||list[k].urlPre);if(url)images.push(url);}var stream=note.video&&note.video.media&&note.video.media.stream;var urls=[];if(stream){pushCodec(stream.h264,urls);if(note.consumer&&note.consumer.originVideoKey){var key=(''+note.consumer.originVideoKey).replace(/^\\//,'');if(key) urls.push('https://sns-video-bd.xhscdn.com/'+key);}pushCodec(stream.h265,urls);}for(var u=0;u<urls.length;u++){if(ok(urls[u])){videoStreamUrl=urls[u];break;}}}}catch(e){e;}if(!ok(videoStreamUrl)&&ok(domVideo)) videoStreamUrl=domVideo;if(isVideoPost&&!ok(videoStreamUrl)&&videoEl){try{videoEl.muted=true;var p=videoEl.play();if(p&&p.then)p.then(function(){},function(ignored){ignored;});}catch(e){e;}}return JSON.stringify({title:title,description:description,body:body,imageUrls:images,videoStreamUrl:videoStreamUrl,isVideoPost:isVideoPost,wallText:wallText,hitLoginWall:hitLoginWall});})()"""

    const val DOUYIN_PAGE_SNAPSHOT_JS = """(function(){var wall=/滑块|拖动验证|安全验证|请登录|验证码|请完成验证|captcha|verify|secsdk|baxia|passport|安全校验/;var wallText=(document.body&&document.body.innerText||'').slice(0,8000);var hitChallenge=wall.test(wallText);var video=document.querySelector('video');var src=video?(video.currentSrc||video.src||''):'';var state=window.__INITIAL_STATE__||window._ROUTER_DATA;try{var result=JSON.stringify({state:state,src:src,hitChallenge:hitChallenge,wallText:wallText});if(result.length<=2500000) return result;}catch(e){e;}return JSON.stringify({src:src,hitChallenge:hitChallenge,wallText:wallText});})()"""

    const val BILI_PAGE_SNAPSHOT_JS = """(function(){var wall=/滑块|拖动验证|安全验证|请登录|captcha|verify|安全校验|请完成验证/;var wallText=(document.body&&document.body.innerText||'').slice(0,8000);var hitChallenge=wall.test(wallText);var video=document.querySelector('video');var src=video?(video.currentSrc||video.src||''):'';return JSON.stringify({src:src,hitChallenge:hitChallenge,wallText:wallText});})()"""

    fun isHttpMediaUrl(url: String?): Boolean =
        !url.isNullOrBlank() && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))

    fun parseXhsPageSnapshot(json: String): XhsPageSnapshot? = runCatching { JSONObject(json) }.getOrNull()?.let { value ->
        val stream = value.optString("videoStreamUrl").trim()
            .takeIf { isHttpMediaUrl(it) && PlatformMediaResolver.networkVideoUrl(SocialPlatform.XHS, it) != null }
        XhsPageSnapshot(value.optBoolean("isVideoPost"), stream,
            value.optString("description").isNotBlank() || value.optString("body").isNotBlank() ||
                value.optJSONArray("imageUrls")?.length().orZero() > 0)
    }

    fun xhsMayCaptureImageSnapshot(snapshot: XhsPageSnapshot) = !snapshot.isVideoPost && snapshot.hasImageOrDescription
    fun mergePendingVideoMeta(pending: String?, streamUrl: String?) = pending?.let {
        if (streamUrl.isNullOrBlank()) it else runCatching { JSONObject(it).apply { put("videoStreamUrl", streamUrl) }.toString() }.getOrNull()
    }

    fun xhsSsrVideoUrl(root: JSONObject, resolve: (String) -> String?): String? {
        fun itemUrls(item: JSONObject) = buildList {
            item.optString("masterUrl").takeIf { it.isNotBlank() }?.let(::add)
            val backups = item.optJSONArray("backupUrls") ?: return@buildList
            for (i in 0 until backups.length()) backups.optString(i).takeIf { it.isNotBlank() }?.let(::add)
        }
        fun codec(name: String): Sequence<String> {
            val lookup = PlatformMediaResolver::findValuesByKey
            val streams = lookup(root, "stream").flatMap { stream ->
                when (stream) {
                    is JSONObject -> stream.optJSONArray(name)?.objects().orEmpty()
                    is JSONArray -> stream.objects().flatMap { entry -> entry.optJSONArray(name)?.objects().orEmpty() }
                    else -> emptyList()
                }.flatMap(::itemUrls)
            }
            val nodes = lookup(root, name).flatMap { entry ->
                when (entry) {
                    is JSONObject -> itemUrls(entry)
                    is JSONArray -> entry.objects().flatMap(::itemUrls)
                    else -> emptyList()
                }
            }
            return (streams + nodes).asSequence()
        }
        val lookup = PlatformMediaResolver::findValuesByKey
        return codec("h264").firstNotNullOfOrNull(resolve) ?: lookup(root, "originVideoKey").filterIsInstance<String>()
            .firstNotNullOfOrNull { raw ->
                val key = raw.trim().trimStart('/')
                if (key.isNotBlank() && "://" !in key) resolve("https://sns-video-bd.xhscdn.com/$key") else null
            } ?: codec("h265").firstNotNullOfOrNull(resolve) ?: (lookup(root, "masterUrl").filterIsInstance<String>() +
            lookup(root, "backupUrls").filterIsInstance<JSONArray>()
                .flatMap { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) } })
            .firstNotNullOfOrNull(resolve)
    }

    fun classifyStream(platform: SocialPlatform, url: String, contentType: String? = null, contentLength: Long? = null, fetchDest: String? = null): StreamKind? {
        if (fetchDest != null && fetchDest !in setOf("video", "audio", "", "empty")) return null
        return StreamUrlClassifier.classify(url, contentType, contentLength)?.takeIf { PlatformMediaResolver.networkVideoUrl(platform, url) != null }
    }

    fun packCapture(url: String, cookie: String?, userAgent: String, referer: String) = CapturedMediaRequest(
        url,
        buildMap {
            put("User-Agent", userAgent); put("Referer", referer)
            cookie?.takeIf { it.isNotBlank() && it.length <= 32_768 && '\r' !in it && '\n' !in it }?.let { put("Cookie", it) }
        },
    )

    fun extractBalancedJson(text: String, startIndex: Int = 0, open: Char = '{', close: Char = '}'): String? {
        val start = text.indexOf(open, startIndex)
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val char = text[index]
            if (inString) {
                when {
                    escaped -> escaped = false
                    char == '\\' -> escaped = true
                    char == '"' -> inString = false
                }
                continue
            }
            when (char) {
                '"' -> inString = true
                open -> depth++
                close -> {
                    depth--
                    if (depth == 0) return text.substring(start, index + 1)
                }
            }
        }
        return null
    }

    fun parseXhsInitialState(html: String): JSONObject? = "__INITIAL_STATE__".let { marker ->
        html.indexOf(marker).takeIf { it >= 0 }?.let { markerIndex ->
            val equalsIndex = html.indexOf('=', markerIndex + marker.length)
            extractBalancedJson(html, if (equalsIndex >= 0) equalsIndex + 1 else markerIndex)
        }
    }?.let { runCatching { JSONObject(undefinedToNull(it)) }.getOrNull() }

    private val undefined = Regex(""""(?:\\.|[^"\\])*"|([:\[,])\s*undefined\b""")

    private fun undefinedToNull(raw: String): String =
        undefined.replace(raw) { match -> match.groups[1]?.value?.plus("null") ?: match.value }

    private fun Int?.orZero() = this ?: 0
}