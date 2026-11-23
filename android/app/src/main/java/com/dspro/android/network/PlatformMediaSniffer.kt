package com.dspro.android.network

import com.dspro.android.media.PlatformMediaResolver
import org.json.JSONObject

internal data class CapturedMediaRequest(val url: String, val headers: Map<String, String>)

internal object PlatformMediaSniffer {
  const val XHS_PAGE_SNAPSHOT_JS = """(function() {
    var wall = /登录后查看|请登录|验证码|滑动拼图|滑块|滑块验证|拖动验证|安全验证|请完成验证|captcha|verify|secsdk|baxia|passport/;
    var wallText = (document.body && document.body.innerText || '').slice(0, 8000);
    var hitLoginWall = wall.test(wallText);
    var video = document.querySelector('video');
    var videoStreamUrl = video ? (video.currentSrc || video.src || '') : '';
    var title = (document.querySelector('meta[property=\"og:title\"]') || {}).content
      || document.title || '';
    var description = (document.querySelector('meta[name=\"description\"]') || {}).content || '';
    var body = '';
  var images = [];
  try {
    var state = window.__INITIAL_STATE__;
    if (state && state.note && state.note.noteDetailMap) {
      var ids = Object.keys(state.note.noteDetailMap);
      if (ids.length) {
        var note = state.note.noteDetailMap[ids[0]].note || {};
        title = note.title || title;
        description = note.desc || description;
        body = note.desc || '';
        var list = note.imageList || [];
        for (var i = 0; i < list.length; i++) {
          var url = list[i] && (list[i].urlDefault || list[i].urlPre);
          if (url) images.push(url);
        }
      }
    }
  } catch (e) {}
    return JSON.stringify({title: title, description: description, body: body,
      imageUrls: images, videoStreamUrl: videoStreamUrl, wallText: wallText, hitLoginWall: hitLoginWall});
  })()"""

    const val DOUYIN_PAGE_SNAPSHOT_JS = """(function() {
    var wall = /滑块|拖动验证|安全验证|请登录|验证码|请完成验证|captcha|verify|secsdk|baxia|passport|安全校验/;
    var wallText = (document.body && document.body.innerText || '').slice(0, 8000);
    var hitChallenge = wall.test(wallText);
    var video = document.querySelector('video');
    var src = video ? (video.currentSrc || video.src || '') : '';
    var state = window.__INITIAL_STATE__ || window._ROUTER_DATA;
    try {
        var result = JSON.stringify({state: state, src: src, hitChallenge: hitChallenge, wallText: wallText});
        if (result.length <= 2500000) return result;
    } catch (e) {}
    return JSON.stringify({src: src, hitChallenge: hitChallenge, wallText: wallText});
  })()"""

    const val BILI_PAGE_SNAPSHOT_JS = """(function() {
    var wall = /滑块|拖动验证|安全验证|请登录|captcha|verify|安全校验|请完成验证/;
    var wallText = (document.body && document.body.innerText || '').slice(0, 8000);
    var hitChallenge = wall.test(wallText);
    var video = document.querySelector('video');
    var src = video ? (video.currentSrc || video.src || '') : '';
    return JSON.stringify({src: src, hitChallenge: hitChallenge, wallText: wallText});
  })()"""

    fun classifyStream(
        platform: SocialPlatform,
        url: String,
        contentType: String? = null,
        contentLength: Long? = null,
        fetchDest: String? = null,
    ): StreamKind? {
        if (fetchDest != null && fetchDest !in setOf("video", "audio", "", "empty")) return null
        val kind = StreamUrlClassifier.classify(url, contentType, contentLength) ?: return null
        return if (PlatformMediaResolver.networkVideoUrl(platform, url) != null) kind else null
    }

    fun packCapture(url: String, cookie: String?, userAgent: String, referer: String): CapturedMediaRequest {
        val headers = LinkedHashMap<String, String>(4)
        headers["User-Agent"] = userAgent
        headers["Referer"] = referer
        cookie?.takeIf { it.isNotBlank() && it.length <= 32_768 && '\r' !in it && '\n' !in it }
            ?.let { headers["Cookie"] = it }
        return CapturedMediaRequest(url, headers)
    }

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

    fun parseXhsInitialState(html: String): JSONObject? {
        val marker = "__INITIAL_STATE__"
        val markerIndex = html.indexOf(marker)
        if (markerIndex < 0) return null
        val equalsIndex = html.indexOf('=', markerIndex + marker.length)
        val raw = extractBalancedJson(html, if (equalsIndex >= 0) equalsIndex + 1 else markerIndex) ?: return null
        val cleaned = undefinedToNull(raw)
        return runCatching { JSONObject(cleaned) }.getOrNull()
    }

    private val undefined = Regex(""""(?:\\.|[^"\\])*"|([:\[,])\s*undefined\b""")

    private fun undefinedToNull(raw: String): String =
        undefined.replace(raw) { match -> match.groups[1]?.value?.plus("null") ?: match.value }
}