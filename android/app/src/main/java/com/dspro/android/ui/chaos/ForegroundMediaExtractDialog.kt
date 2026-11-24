package com.dspro.android.ui.chaos

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebViewClient
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.dspro.android.media.DirectMediaPayload
import com.dspro.android.media.PlatformMediaResolver
import com.dspro.android.media.PodcastLinkResolver
import com.dspro.android.network.GhostSnifferParser
import com.dspro.android.network.PlatformMediaSniffer
import com.dspro.android.network.PlatformWebViewClient
import com.dspro.android.network.StreamKind
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.blockedPlatformRequest
import com.dspro.android.network.configurePlatformWebView
import com.dspro.android.network.destroyPlatformWebView
import com.dspro.android.network.evaluatePlatformJavascript
import com.dspro.android.network.webUri
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONTokener
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

private const val DEFAULT_EXTRACT_TIMEOUT_MS = 20_000L
private const val CHALLENGE_EXTRACT_TIMEOUT_MS = 90_000L
private const val GENTLE_HINT_DELAY_MS = 10_000L
private const val AUDIO_SNAPSHOT_JS =
    """(function(){var audio=document.querySelector('audio');var flags=/付费试听|购买后收听|订阅后收听|登录后收听|subscribers only/i;return JSON.stringify({restricted:!!(audio&&audio.mediaKeys)||flags.test((document.body&&document.body.innerText||'').slice(0,12000)),src:audio?(audio.currentSrc||audio.src||''):''});})()"""

@Composable
internal fun ForegroundMediaExtractDialog(
    pageUrl: String,
    onDismiss: (String?) -> Unit,
    onExtracted: (DirectMediaPayload) -> Unit,
    onImportLocalVideo: (() -> Unit)? = null,
) {
    val platform = remember(pageUrl) { GhostSnifferParser.platform(pageUrl) }
    val podcast = remember(pageUrl) { PodcastLinkResolver.platformTitle(pageUrl) }
    if (podcast == null && platform != SocialPlatform.XHS && platform != SocialPlatform.DOUYIN) return
    val audioRequest = remember(pageUrl) { AtomicReference<String?>() }
    val dismiss by rememberUpdatedState(onDismiss)
    val deliver by rememberUpdatedState(onExtracted)
    val importLocal by rememberUpdatedState(onImportLocalVideo)
    val finished = remember(pageUrl) { AtomicBoolean() }
    val handler = remember(pageUrl) { Handler(Looper.getMainLooper()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val background = MaterialTheme.colorScheme.surface.toArgb()
    val hintColors = MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
    var web by remember(pageUrl) { mutableStateOf<WebView?>(null) }
    var ready by remember(pageUrl) { mutableStateOf(false) }
    var challenge by remember(pageUrl) { mutableStateOf(false) }
    var gentleHint by remember(pageUrl) { mutableStateOf(false) }
    var timedOut by remember(pageUrl) { mutableStateOf(false) }
    var waitingForVideoStream by remember(pageUrl) { mutableStateOf(false) }
    val pendingVideoMeta = remember(pageUrl) { AtomicReference<String?>(null) }
    fun release(rendererGone: Boolean = false) {
        val view = web ?: return
        web = null
        ready = false
        (view.parent as? ViewGroup)?.removeView(view)
        view.destroyPlatformWebView(clearPage = true, rendererGone = rendererGone)
    }

    fun close(message: String? = null) {
        if (!finished.compareAndSet(false, true)) return
        release()
        dismiss(message)
    }

    fun capture(streamUrl: String? = null, pageExtractJson: String? = null) {
        if (!finished.compareAndSet(false, true)) return
        handler.post {
            val view = web ?: return@post
            val referer = view.url?.takeIf { it.isNotBlank() } ?: pageUrl
            val cookie = CookieManager.getInstance().getCookie(referer).takeIf { podcast == null }
            val headers = streamUrl?.let { url ->
                PlatformMediaSniffer.packCapture(
                    url, cookie, view.settings.userAgentString, referer,
                ).headers
            }.orEmpty()
            val extractJson = pageExtractJson ?: PlatformMediaSniffer.mergePendingVideoMeta(pendingVideoMeta.get(), streamUrl)
            CookieManager.getInstance().flush()
            release()
            deliver(DirectMediaPayload(pageUrl, streamUrl, cookie, headers, extractJson))
        }
    }

    fun noteChallenge(wallText: String, fromWallFlag: Boolean) {
        if (fromWallFlag || wallText.isNotBlank() && PlatformMediaResolver.snapshotHitPlatformChallenge(wallText)) {
            challenge = true
            gentleHint = false
        }
    }

    DisposableEffect(lifecycle, pageUrl) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) close() }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            finished.set(true)
            handler.removeCallbacksAndMessages(null)
            release()
        }
    }
    LaunchedEffect(pageUrl, challenge) {
        delay(if (challenge) CHALLENGE_EXTRACT_TIMEOUT_MS else DEFAULT_EXTRACT_TIMEOUT_MS)
        if (!finished.get()) {
            timedOut = true
            gentleHint = true
            close("页面提取超时，可以重试")
        }
    }
    LaunchedEffect(pageUrl, ready, challenge) {
        if (!ready || challenge) return@LaunchedEffect
        delay(GENTLE_HINT_DELAY_MS)
        if (!finished.get() && !challenge) gentleHint = true
    }
    LaunchedEffect(web, ready, pageUrl) {
        val view = web ?: return@LaunchedEffect
        if (!ready) return@LaunchedEffect
        while (!finished.get()) {
            val currentPage = view.url.orEmpty()
            val script = when {
                podcast != null -> AUDIO_SNAPSHOT_JS
                platform == SocialPlatform.XHS -> PlatformMediaSniffer.XHS_PAGE_SNAPSHOT_JS
                platform == SocialPlatform.BILIBILI -> PlatformMediaSniffer.BILI_PAGE_SNAPSHOT_JS
                else -> PlatformMediaSniffer.DOUYIN_PAGE_SNAPSHOT_JS
            }
            val result = withTimeoutOrNull(2_000) { view.evaluatePlatformJavascript(script) }
            val snapshot = result?.let { runCatching { JSONTokener(it).nextValue() as? String }.getOrNull() }
            if (snapshot != null && view.url == currentPage) {
                val parsed = runCatching { JSONObject(snapshot) }.getOrNull()
                if (parsed != null) {
                    val wallText = parsed.optString("wallText", "")
                    val hitWall = parsed.optBoolean("hitLoginWall") || parsed.optBoolean("hitChallenge")
                    if (podcast == null) noteChallenge(wallText, hitWall)
                }
                if (podcast == null && platform == SocialPlatform.XHS) {
                    val sniffed = GhostSnifferParser.parse(snapshot, platform, currentPage)
                    val xhs = PlatformMediaSniffer.parseXhsPageSnapshot(snapshot)
                    when {
                        sniffed?.hitLoginWall == true -> Unit
                        PlatformMediaSniffer.isHttpMediaUrl(sniffed?.videoStreamUrl) -> capture(sniffed?.videoStreamUrl, snapshot)
                        xhs?.isVideoPost == true -> {
                            pendingVideoMeta.compareAndSet(null, snapshot); waitingForVideoStream = true
                        }
                        xhs != null && PlatformMediaSniffer.xhsMayCaptureImageSnapshot(xhs) -> capture(pageExtractJson = snapshot)
                        else -> Unit
                    }
                } else if (podcast == null && platform != null) {
                    val resolved = PlatformMediaResolver.pageVideoUrl(platform, currentPage, snapshot)
                        ?: parsed?.optString("src", "")?.takeIf { it.isNotBlank() && !it.startsWith("blob:", true) }
                            ?.let { PlatformMediaResolver.networkVideoUrl(platform, it) }
                    resolved?.let { capture(it) }
                } else if (parsed != null) {
                    if (parsed.optBoolean("restricted")) {
                        capture(pageUrl)
                    } else {
                        val source = webUri(parsed.optString("src", ""))?.takeIf { it.scheme == "https" }
                        (source?.toASCIIString() ?: audioRequest.getAndSet(null))?.let(::capture)
                    }
                }
            }
            delay(800)
        }
    }

    val statusBanner = when {
        challenge -> "检测到平台验证或登录墙，请在下方划过验证，通过后将自动继续抓取"
        waitingForVideoStream -> "检测到视频，正在捕获视频流（如未播放请轻点画面）…"
        gentleHint || timedOut -> "尚未抓到视频流：可在下方点击播放，或一键从相册/文件导入本地视频"
        else -> "页面加载或起播后自动捕获，如遇验证请手动完成"
    }

    Dialog(onDismissRequest = { close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.fillMaxWidth(0.94f)) {
            Surface(Modifier.fillMaxWidth().height(maxHeight * 0.62f), shape = MaterialTheme.shapes.large) {
                Column {
                    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("页面提取 · ${podcast ?: platform?.label}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { close() },
                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
                            Text("关闭")
                        }
                    }
                    Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp), color = hintColors.first) {
                        Text(statusBanner, Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall, color = hintColors.second)
                    }
                    AndroidView(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        factory = { context ->
                            FrameLayout(context).apply {
                                val view = WebView(context)
                                web = view
                                addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                                view.setBackgroundColor(background)
                                view.configurePlatformWebView(loadImages = true)
                                CookieManager.getInstance().setAcceptThirdPartyCookies(view, podcast == null)
                                view.settings.apply {
                                    userAgentString = if (platform == SocialPlatform.XHS)
                                        PlatformMediaResolver.DESKTOP_CHROME_UA else PlatformMediaResolver.MOBILE_SAFARI_UA
                                    useWideViewPort = true
                                    loadWithOverviewMode = true
                                    builtInZoomControls = true
                                    displayZoomControls = false
                                }
                                val policy = platform?.let { PlatformWebViewClient(it, allowMedia = true) }
                                fun allowedPage(raw: String) = webUri(raw)?.scheme == "https" &&
                                    PodcastLinkResolver.platformTitle(raw) == podcast
                                view.webViewClient = object : WebViewClient() {
                                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                        if (webUri(request.url.toString()) == null) return true
                                        if (!request.isForMainFrame) return false
                                        return policy?.shouldOverrideUrlLoading(view, request) ?: !allowedPage(request.url.toString())
                                    }

                                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                        val url = request.url.toString()
                                        if (!request.isForMainFrame && request.url.scheme == "https") {
                                            if (request.method == "GET") {
                                                if (platform != null) {
                                                    val destination = request.requestHeaders.entries.firstOrNull {
                                                        it.key.equals("Sec-Fetch-Dest", true)
                                                    }?.value
                                                    val contentType = request.requestHeaders.entries.firstOrNull {
                                                        it.key.equals("Content-Type", true)
                                                    }?.value
                                                    val sniffed = PlatformMediaSniffer.classifyStream(
                                                        platform, url, contentType, null, destination,
                                                    )
                                                    if (sniffed == StreamKind.VIDEO) {
                                                        capture(url, pendingVideoMeta.get())
                                                    } else PlatformMediaResolver.networkVideoUrl(platform, url)
                                                        ?.let { capture(it, pendingVideoMeta.get()) }
                                                } else {
                                                    val uri = webUri(url)
                                                    val destination = request.requestHeaders.entries.firstOrNull {
                                                        it.key.equals("Sec-Fetch-Dest", true)
                                                    }?.value
                                                    val accept = request.requestHeaders.entries.firstOrNull {
                                                        it.key.equals("Accept", true)
                                                    }?.value.orEmpty()
                                                    if (uri != null && (destination == "audio" || PodcastLinkResolver.isAudio(uri, accept))) {
                                                        audioRequest.compareAndSet(null, url)
                                                    }
                                                }
                                            }
                                            return null
                                        }
                                        return if (policy != null) policy.shouldInterceptRequest(view, request)
                                        else if (request.isForMainFrame && allowedPage(url)) null else blockedPlatformRequest()
                                    }

                                    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { ready = false }
                                    override fun onPageFinished(view: WebView, url: String) { ready = true }

                                    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                        if (request.isForMainFrame) close("页面加载失败，可以重试")
                                    }

                                    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                        finished.set(true)
                                        release(rendererGone = true)
                                        dismiss("平台页面已关闭，可以重试")
                                        return true
                                    }
                                }
                                view.loadUrl(if (podcast == null) pageUrl else pageUrl.replaceFirst("http://", "https://"))
                            }
                        },
                        onReset = null,
                        onRelease = { release() },
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
                    ) {
                        if (importLocal != null) {
                            TextButton(
                                onClick = {
                                    if (!finished.compareAndSet(false, true)) return@TextButton
                                    release()
                                    importLocal?.invoke()
                                },
                                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.primary),
                            ) { Text("从相册/文件导入视频") }
                        }
                    }
                }
            }
        }
    }
}