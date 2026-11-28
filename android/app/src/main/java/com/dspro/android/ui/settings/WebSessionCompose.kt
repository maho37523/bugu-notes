package com.dspro.android.ui.settings

import android.webkit.CookieManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.dspro.android.network.hasLoginCookie
import com.dspro.android.network.platformCookies
import com.dspro.android.network.SocialPlatform
import com.dspro.android.ui.LocalOverlayTransitionSettled
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val passportPlatforms = listOf(SocialPlatform.BILIBILI, SocialPlatform.DOUYIN, SocialPlatform.XHS)

@Composable
internal fun rememberWebSessionState(revision: Int, enabled: Boolean = true): Map<SocialPlatform, Boolean> {
    var saved by remember { mutableStateOf(WebSessionSnapshotCache.current()) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val transitionSettled = LocalOverlayTransitionSettled.current
    LaunchedEffect(lifecycle, revision, enabled, transitionSettled) {
        if (!enabled) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            if (!transitionSettled) return@repeatOnLifecycle
            withFrameNanos { }
            val refreshed = withContext(Dispatchers.IO) {
                val manager = CookieManager.getInstance()
                passportPlatforms.associateWith { platform ->
                    platform.hasLoginCookie(platformCookies(platform, manager::getCookie))
                }
            }
            WebSessionSnapshotCache.update(refreshed)
            saved = refreshed
        }
    }
    return saved
}