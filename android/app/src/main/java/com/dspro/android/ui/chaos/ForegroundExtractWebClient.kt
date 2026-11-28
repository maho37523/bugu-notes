package com.dspro.android.ui.chaos

import android.graphics.Bitmap
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import com.dspro.android.media.PlatformMediaResolver
import com.dspro.android.media.PodcastLinkResolver
import com.dspro.android.network.PlatformMediaSniffer
import com.dspro.android.network.PlatformWebViewClient
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.StreamKind
import com.dspro.android.network.blockedPlatformRequest
import com.dspro.android.network.webUri
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

internal fun foregroundExtractWebClient(
    platform: SocialPlatform?,
    podcast: String?,
    policy: PlatformWebViewClient?,
    pendingVideoMeta: AtomicReference<String?>,
    audioRequest: AtomicReference<String?>,
    capture: (String?, String?) -> Unit,
    finished: AtomicBoolean,
    close: (String?) -> Unit,
    release: (Boolean) -> Unit,
    dismiss: (String?) -> Unit,
    onReady: (Boolean) -> Unit,
): WebViewClient {
    fun allowedPage(raw: String) =
        (webUri(raw)?.scheme.equals("http", true) || webUri(raw)?.scheme.equals("https", true)) &&
            PodcastLinkResolver.platformTitle(raw) == podcast
    return object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            if (webUri(request.url.toString()) == null) return true
            if (!request.isForMainFrame) return false
            return policy?.shouldOverrideUrlLoading(view, request) ?: !allowedPage(request.url.toString())
        }

        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url.toString()
            val scheme = request.url.scheme.orEmpty()
            if (!request.isForMainFrame && (scheme.equals("http", true) || scheme.equals("https", true)) && request.method == "GET") {
                val destination = request.requestHeaders.entries.firstOrNull { it.key.equals("Sec-Fetch-Dest", true) }?.value
                val contentType = request.requestHeaders.entries.firstOrNull { it.key.equals("Content-Type", true) }?.value
                if (platform != null) {
                    val sniffed = PlatformMediaSniffer.classifyStream(platform, url, contentType, null, destination)
                    if (sniffed == StreamKind.VIDEO || PlatformMediaSniffer.logXhsForegroundIntercept(url, scheme, request.url.host.orEmpty())) {
                        capture(url, PlatformMediaSniffer.mergePendingVideoMeta(pendingVideoMeta.get(), url))
                    } else PlatformMediaResolver.networkVideoUrl(platform, url)
                        ?.let { capture(it, PlatformMediaSniffer.mergePendingVideoMeta(pendingVideoMeta.get(), it)) }
                } else {
                    val uri = webUri(url)
                    val accept = request.requestHeaders.entries.firstOrNull { it.key.equals("Accept", true) }?.value.orEmpty()
                    if (uri != null && (destination == "audio" || PodcastLinkResolver.isAudio(uri, accept))) {
                        audioRequest.compareAndSet(null, url)
                    }
                }
                return null
            }
            return if (policy != null) policy.shouldInterceptRequest(view, request)
            else if (request.isForMainFrame && allowedPage(url)) null else blockedPlatformRequest()
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { onReady(false) }
        override fun onPageFinished(view: WebView, url: String) { onReady(true) }
        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
            if (request.isForMainFrame) close("页面加载失败，可以重试")
        }

        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
            finished.set(true)
            release(true)
            dismiss("平台页面已关闭，可以重试")
            return true
        }
    }
}