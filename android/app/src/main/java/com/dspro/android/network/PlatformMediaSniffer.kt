package com.dspro.android.network

import com.dspro.android.media.DistillTrace
import com.dspro.android.media.PlatformMediaResolver
import com.dspro.android.media.XhsPostClassifier
import org.json.JSONArray
import org.json.JSONObject

internal data class CapturedMediaRequest(val url: String, val headers: Map<String, String>)

internal data class XhsPageSnapshot(val isVideoPost: Boolean, val videoStreamUrl: String?, val hasImageOrDescription: Boolean)

internal object PlatformMediaSniffer {
    const val XHS_PAGE_SNAPSHOT_JS = """(function(){var wall=/登录后查看|请登录|验证码|滑动拼图|滑块|滑块验证|拖动验证|安全验证|请完成验证|captcha|verify|secsdk|baxia|passport/;var wallText=(document.body&&document.body.innerText||'').slice(0,8000);var hitLoginWall=wall.test(wallText);var videoEl=document.querySelector('video');var domVideo=videoEl?(videoEl.currentSrc||videoEl.src||''):'';var ogVideo=!!document.querySelector('meta[property="og:video"],meta[property^="og:video:"]');var title=(document.querySelector('meta[property="og:title"]')||{}).content||document.title||'';var description=(document.querySelector('meta[name="description"]')||{}).content||'';var body='';var images=[];var isVideoPost=ogVideo||!!videoEl;var noteType='';var videoStreamUrls=[];function ok(u){return u&&(u.indexOf('http://')===0||u.indexOf('https://')===0);}function pushCodec(arr,out){if(!arr) return;var i=0;for(;i<arr.length;i++){var it=arr[i]||{};if(it.masterUrl) out.push(it.masterUrl);var bk=it.backupUrls||[];for(var j=0;j<bk.length;j++) out.push(bk[j]);}}var videoStreamUrl='';try{var state=window.__INITIAL_STATE__;if(state&&state.note&&state.note.noteDetailMap){var ids=Object.keys(state.note.noteDetailMap);if(ids.length){var note=state.note.noteDetailMap[ids[0]].note||{};noteType=(''+(note.type||'')).toLowerCase();title=note.title||title;description=note.desc||description;body=note.desc||'';var domDesc=document.querySelector('#detail-desc,.note-content');if(domDesc&&domDesc.innerText) body=(body?body+'\n':'')+domDesc.innerText.trim();if(noteType==='normal'){isVideoPost=false;}else if(noteType==='video'){isVideoPost=true;}else{isVideoPost=isVideoPost||!!note.video;}var list=note.imageList||[];for(var k=0;k<list.length;k++){var url=list[k]&&(list[k].urlDefault||list[k].urlPre);if(url)images.push(url);}var stream=note.video&&note.video.media&&note.video.media.stream;var urls=[];if(isVideoPost&&note.video){pushCodec(stream&&stream.h264,urls);if(note.consumer&&note.consumer.originVideoKey){var key=(''+note.consumer.originVideoKey).replace(/^\\//,'');if(key) urls.push('https://sns-video-bd.xhscdn.com/'+key);}pushCodec(stream&&stream.h265,urls);}videoStreamUrls=urls.filter(function(u){return ok(u);});for(var u=0;u<videoStreamUrls.length;u++){videoStreamUrl=videoStreamUrls[u];break;}}}}catch(e){e;}if(!ok(videoStreamUrl)&&ok(domVideo)&&domVideo.indexOf('blob:')!==0) videoStreamUrl=domVideo;if(isVideoPost&&!ok(videoStreamUrl)&&videoEl){try{videoEl.muted=true;var p=videoEl.play();if(p&&p.then)p.then(function(){},function(ignored){ignored;});}catch(e){e;}}return JSON.stringify({title:title,description:description,body:body,imageUrls:images,videoStreamUrl:videoStreamUrl,videoStreamUrls:videoStreamUrls,noteType:noteType,isVideoPost:isVideoPost,wallText:wallText,hitLoginWall:hitLoginWall});})()"""

    const val DOUYIN_PAGE_SNAPSHOT_JS = """(function(){var wall=/滑块|拖动验证|安全验证|请登录|验证码|请完成验证|captcha|verify|secsdk|baxia|passport|安全校验/;var wallText=(document.body&&document.body.innerText||'').slice(0,8000);var hitChallenge=wall.test(wallText);var video=document.querySelector('video');var src=video?(video.currentSrc||video.src||''):'';var state=window.__INITIAL_STATE__||window._ROUTER_DATA;try{var result=JSON.stringify({state:state,src:src,hitChallenge:hitChallenge,wallText:wallText});if(result.length<=2500000) return result;}catch(e){e;}return JSON.stringify({src:src,hitChallenge:hitChallenge,wallText:wallText});})()"""

    const val BILI_PAGE_SNAPSHOT_JS = """(function(){var wall=/滑块|拖动验证|安全验证|请登录|captcha|verify|安全校验|请完成验证/;var wallText=(document.body&&document.body.innerText||'').slice(0,8000);var hitChallenge=wall.test(wallText);var video=document.querySelector('video');var src=video?(video.currentSrc||video.src||''):'';return JSON.stringify({src:src,hitChallenge:hitChallenge,wallText:wallText});})()"""

    fun isHttpMediaUrl(url: String?): Boolean =
        !url.isNullOrBlank() && (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true))

    fun parseXhsPageSnapshot(json: String): XhsPageSnapshot? = runCatching { JSONObject(json) }.getOrNull()?.let { value ->
        val noteType = value.optString("noteType").trim().lowercase()
        val isVideo = when (noteType) {
            "normal" -> false
            "video" -> true
            else -> value.optBoolean("isVideoPost")
        }
        fun keep(url: String) = isHttpMediaUrl(url) && XhsPostClassifier.isXhsVideoUrl(url)
        val streams = buildList {
            value.optJSONArray("videoStreamUrls")?.let { arr ->
                for (i in 0 until arr.length()) arr.optString(i).takeIf(::keep)?.let(::add)
            }
            value.optString("videoStreamUrl").trim().takeIf(::keep)?.let(::add)
        }.distinct()
        val stream = streams.firstOrNull()
        XhsPageSnapshot(isVideo, stream,
            value.optString("description").isNotBlank() || value.optString("body").isNotBlank() ||
                value.optJSONArray("imageUrls")?.length().orZero() > 0)
    }

    fun xhsMayCaptureImageSnapshot(snapshot: XhsPageSnapshot) = !snapshot.isVideoPost && snapshot.hasImageOrDescription

    fun logXhsForegroundIntercept(url: String, scheme: String, host: String): Boolean {
        if (!XhsPostClassifier.isXhsVideoUrl(url)) return false
        DistillTrace.i("xhs_fg_intercept", mapOf("scheme" to scheme, "host" to host))
        return true
    }
    fun mergePendingVideoMeta(pending: String?, streamUrl: String?) = pending?.let {
        if (streamUrl.isNullOrBlank()) it else runCatching {
            JSONObject(it).apply {
                put("videoStreamUrl", streamUrl)
                val urls = optJSONArray("videoStreamUrls") ?: JSONArray().also { put("videoStreamUrls", it) }
                if (urls.length() == 0 || urls.optString(0) != streamUrl) {
                    val next = JSONArray()
                    next.put(streamUrl)
                    for (i in 0 until urls.length()) {
                        val other = urls.optString(i)
                        if (other != streamUrl) next.put(other)
                    }
                    put("videoStreamUrls", next)
                }
            }.toString()
        }.getOrNull()
    }

    fun classifyStream(platform: SocialPlatform, url: String, contentType: String? = null, contentLength: Long? = null, fetchDest: String? = null): StreamKind? {
        if (fetchDest != null && fetchDest !in setOf("video", "audio", "", "empty")) return null
        return StreamUrlClassifier.classify(url, contentType, contentLength)?.takeIf {
            platform != SocialPlatform.XHS && PlatformMediaResolver.networkVideoUrl(platform, url) != null ||
                platform == SocialPlatform.XHS && XhsPostClassifier.isXhsVideoUrl(url)
        }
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