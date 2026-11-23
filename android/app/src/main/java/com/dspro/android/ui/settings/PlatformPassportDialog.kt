package com.dspro.android.ui.settings

import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dspro.android.media.PlatformMediaResolver
import com.dspro.android.network.clearPlatformWebSession
import com.dspro.android.network.hasLoginCookie
import com.dspro.android.network.platformCookies
import com.dspro.android.network.PlatformWebViewClient
import com.dspro.android.network.SocialPlatform
import com.dspro.android.network.configurePlatformWebView
import com.dspro.android.network.destroyPlatformWebView
import com.dspro.android.network.webUri
import com.dspro.android.ui.DshSheetShape
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val passportPlatforms = listOf(SocialPlatform.BILIBILI, SocialPlatform.DOUYIN, SocialPlatform.XHS)
private const val PASSPORT_LOAD_TIMEOUT_MS = 30_000L

@Composable
private fun rememberWebSessionState(revision: Int, enabled: Boolean = true): Map<SocialPlatform, Boolean> {
    var saved by remember { mutableStateOf<Map<SocialPlatform, Boolean>>(emptyMap()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, revision, enabled) {
        if (!enabled) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val manager = CookieManager.getInstance()
                saved = passportPlatforms.associateWith { platform ->
                    platform.hasLoginCookie(platformCookies(platform, manager::getCookie))
                }
                delay(1_000)
            }
        }
    }
    return saved
}

private suspend fun flushWebSessions(): Boolean = withContext(Dispatchers.IO) {
    runCatching { CookieManager.getInstance().flush() }.isSuccess
}

private fun SocialPlatform.passportUrl(): String = when (this) {
    SocialPlatform.BILIBILI -> "https://passport.bilibili.com/h5-app/passport/login"
    SocialPlatform.XHS -> "https://www.xiaohongshu.com/explore"
    SocialPlatform.DOUYIN, SocialPlatform.YOUTUBE -> homeUrl
}

@Suppress("DEPRECATION")
private fun WebView.configurePassportWebView(platform: SocialPlatform) {
    configurePlatformWebView(loadImages = true)
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    settings.apply {
        databaseEnabled = true
        if (platform == SocialPlatform.DOUYIN || platform == SocialPlatform.XHS) {
            userAgentString = if (platform == SocialPlatform.DOUYIN) {
                PlatformMediaResolver.MOBILE_SAFARI_UA
            } else {
                PlatformMediaResolver.DESKTOP_CHROME_UA
            }
            useWideViewPort = true
            loadWithOverviewMode = true
            setSupportZoom(true)
            builtInZoomControls = true
            displayZoomControls = false
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlatformPassportEntry() {
    var showPassport by rememberSaveable { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    val saved = rememberWebSessionState(revision, enabled = !showPassport)
    val scheme = MaterialTheme.colorScheme
    Surface(onClick = { showPassport = true }, modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = scheme.surfaceVariant, contentColor = scheme.onSurface) {
        Row(Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Outlined.Key, null)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("已保存的网页会话", style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (platform in passportPlatforms) {
                        val hasSession = saved[platform]
                        val status = when (hasSession) {
                            true -> "已保存"
                            false -> "未保存"
                            null -> "检测中"
                        }
                        Surface(shape = MaterialTheme.shapes.small,
                            color = if (hasSession == true) scheme.secondaryContainer else scheme.surface,
                            contentColor = if (hasSession == true) scheme.onSecondaryContainer else scheme.onSurface) {
                            Text("${platform.label} · $status", Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
            Icon(Icons.Outlined.ChevronRight, null)
        }
    }
    if (showPassport) PlatformPassportDialog(
        initial = SocialPlatform.BILIBILI,
        onDismiss = { showPassport = false },
        onSaved = { revision++ },
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlatformPassportDialog(
    initial: SocialPlatform = SocialPlatform.DOUYIN,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
) {
    var selected by rememberSaveable(initial) { mutableStateOf(initial) }
    var revision by remember { mutableIntStateOf(0) }
    var verifyVisible by rememberSaveable { mutableStateOf(false) }
    val saved = rememberWebSessionState(revision)
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var webView by remember { mutableStateOf<WebView?>(null) }
    var saveFailed by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    val pageBackground = scheme.surface.toArgb()
    val actions = ButtonDefaults.textButtonColors(contentColor = scheme.onSurface)
    val dismiss: () -> Unit = {
        scope.launch {
            if (flushWebSessions()) {
                onSaved()
                onDismiss()
            } else {
                saveFailed = true
            }
        }
    }
    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth(0.94f).height(560.dp), shape = DshSheetShape) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("已保存的网页会话", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(colors = actions, onClick = dismiss) { Text("关闭") }
                }
                FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    passportPlatforms.forEach { platform ->
                        FilterChip(
                            selected == platform, { selected = platform; verifyVisible = false }, enabled = true,
                            label = {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(platform.label)
                                    Text(
                                        if (saved[platform] == true) "已保存" else "未保存",
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                                }
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                labelColor = scheme.onSurface, selectedLabelColor = scheme.onSurface,
                            ),
                        )
                    }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(colors = actions, onClick = { verifyVisible = true; saveFailed = false }) {
                        Text("重新验证")
                    }
                    TextButton(colors = actions, onClick = {
                        scope.launch(Dispatchers.IO) {
                            clearPlatformWebSession(selected)
                            revision++
                        }
                    }) { Text("清除") }
                }
                Text(
                    if (saveFailed) "网页会话保存失败，请重试。" else "过盾后的 Cookie 会保存在本机，用于排障与续传，无需提前登录。",
                    Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (verifyVisible) key(selected) {
                    var pageError by remember { mutableStateOf<String?>(null) }
                    var loading by remember { mutableStateOf(true) }
                    var rendererGone by remember { mutableStateOf(false) }
                    val error = pageError
                    LaunchedEffect(loading, error) {
                        if (loading && error == null) {
                            delay(PASSPORT_LOAD_TIMEOUT_MS)
                            pageError = "平台页面加载超时，请重试。"
                        }
                    }
                    if (error != null) {
                        Column(Modifier.fillMaxWidth().weight(1f).padding(12.dp)) {
                            Text(error, color = scheme.error, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClick = { loading = true; rendererGone = false; pageError = null }, colors = actions) {
                                Text("重试加载")
                            }
                        }
                    } else {
                        AndroidView(
                            modifier = Modifier.fillMaxWidth().weight(1f),
                            factory = { context ->
                                WebView(context).apply {
                                    setBackgroundColor(pageBackground)
                                    configurePassportWebView(selected)
                                    webViewClient = object : PlatformWebViewClient(selected, allowMedia = true) {
                                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                            if (request.url.scheme != "https") return true
                                            return request.isForMainFrame && super.shouldOverrideUrlLoading(view, request)
                                        }

                                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                            if (!request.isForMainFrame && request.url.scheme == "https") return null
                                            return super.shouldInterceptRequest(view, request)
                                        }

                                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                                            loading = true
                                        }

                                        override fun onPageFinished(view: WebView, url: String) {
                                            loading = false
                                            if (webUri(url)?.host != null) revision++
                                        }

                                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                            if (request.isForMainFrame) pageError = "无法打开平台页面，请检查网络后重试。"
                                        }

                                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                            rendererGone = true
                                            if (webView === view) webView = null
                                            pageError = "平台页面已关闭，请重试加载。"
                                            return true
                                        }
                                    }
                                    webView = this
                                    loadUrl(selected.passportUrl())
                                }
                            },
                            onReset = null,
                            onRelease = { released ->
                                if (webView === released) webView = null
                                released.destroyPlatformWebView(rendererGone = rendererGone)
                            },
                        )
                    }
                } else {
                    Column(Modifier.fillMaxWidth().weight(1f).padding(12.dp)) {
                        Text("选择平台后可重新验证或清除对应会话。", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}