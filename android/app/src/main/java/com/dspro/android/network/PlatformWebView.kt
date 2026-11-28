package com.dspro.android.network

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume

@SuppressLint("SetJavaScriptEnabled")
internal fun WebView.configurePlatformWebView(loadImages: Boolean) {
    settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        loadsImagesAutomatically = loadImages
        mediaPlaybackRequiresUserGesture = true
        userAgentString = MOBILE_UA
        allowFileAccess = false
        allowContentAccess = false
        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        javaScriptCanOpenWindowsAutomatically = false
        setSupportMultipleWindows(false)
    }
    CookieManager.getInstance().setAcceptCookie(true)
}

internal suspend fun WebView.evaluatePlatformJavascript(script: String): String? = suspendCancellableCoroutine { result ->
    evaluateJavascript(script) { if (result.isActive) result.resume(it) }
}

internal fun WebView.destroyPlatformWebView(clearPage: Boolean = false, rendererGone: Boolean = false) {
    try {
        if (!rendererGone) {
            stopLoading()
            if (clearPage) loadUrl("about:blank")
        }
    } finally {
        try {
            removeAllViews()
        } finally {
            destroy()
        }
    }
}

internal open class PlatformWebViewClient(
    private val platform: SocialPlatform,
    private val allowMedia: Boolean,
) : WebViewClient() {
    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = webUri(request.url.toString()) ?: return true
        if (!uri.scheme.equals("http", true) && !uri.scheme.equals("https", true)) return true
        return if (request.isForMainFrame) !platform.acceptsPage(uri) else !platform.acceptsResource(uri)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val uri = webUri(request.url.toString())
        val destination = request.requestHeaders.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", true) }?.value
        val mediaPath = uri?.path.orEmpty().substringAfterLast('/').substringAfterLast('.', "").lowercase()
        val allowed = uri != null && (uri.scheme.equals("http", true) || uri.scheme.equals("https", true)) && when {
            request.isForMainFrame -> platform.acceptsPage(uri)
            !allowMedia && (destination in setOf("video", "audio", "track") ||
                mediaPath in setOf("mp4", "m4s", "m3u8", "webm", "flv", "mpd", "mp3")) -> false
            else -> platform.acceptsResource(uri)
        }
        return if (allowed) null else blockedPlatformRequest()
    }
}

internal fun blockedPlatformRequest() = WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
    emptyMap(), ByteArrayInputStream(byteArrayOf()))
