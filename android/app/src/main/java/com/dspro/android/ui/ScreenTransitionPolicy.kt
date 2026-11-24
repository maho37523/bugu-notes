package com.dspro.android.ui

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.ui.unit.IntOffset

private fun paperClip(enter: EnterTransition, exit: ExitTransition) =
    ContentTransform(enter, exit, sizeTransform = SizeTransform(clip = true))

internal enum class TopRouteKey {
    Loading,
    Workspace,
    Search,
    Projects,
    Settings,
    Api,
    Memory,
    NoteEditor,
    StandaloneChat,
}

internal enum class TopTransitionKind {
    None,
    Push,
    Pop,
    Crossfade,
}

internal object ScreenTransitionPolicy {
    fun routeKey(chatLoaded: Boolean, screen: Screen): TopRouteKey {
        if (!chatLoaded) return TopRouteKey.Loading
        return when (screen) {
            Screen.Library, Screen.Archive, Screen.Trash -> TopRouteKey.Workspace
            Screen.Search -> TopRouteKey.Search
            Screen.Projects -> TopRouteKey.Projects
            Screen.Settings -> TopRouteKey.Settings
            Screen.Api -> TopRouteKey.Api
            Screen.Memory -> TopRouteKey.Memory
            Screen.NoteEditor -> TopRouteKey.NoteEditor
            Screen.StandaloneChat -> TopRouteKey.StandaloneChat
        }
    }

    fun transitionKind(from: TopRouteKey, to: TopRouteKey): TopTransitionKind {
        if (from == TopRouteKey.Loading || to == TopRouteKey.Loading || from == to) {
            return TopTransitionKind.None
        }
        if (from == TopRouteKey.NoteEditor && to == TopRouteKey.Settings) return TopTransitionKind.Push
        if (from == TopRouteKey.Settings && to == TopRouteKey.NoteEditor) return TopTransitionKind.Pop
        val fromDepth = depth(from)
        val toDepth = depth(to)
        return when {
            fromDepth < toDepth -> TopTransitionKind.Push
            fromDepth > toDepth -> TopTransitionKind.Pop
            else -> TopTransitionKind.Crossfade
        }
    }

    private fun depth(key: TopRouteKey): Int = when (key) {
        TopRouteKey.Workspace -> 0
        TopRouteKey.Search, TopRouteKey.Projects, TopRouteKey.Settings, TopRouteKey.StandaloneChat -> 1
        TopRouteKey.NoteEditor, TopRouteKey.Api, TopRouteKey.Memory -> 2
        TopRouteKey.Loading -> -1
    }
}

internal object PaperContentTransforms {
    fun none(): ContentTransform = paperClip(EnterTransition.None, ExitTransition.None)

    fun tab(forward: Boolean, ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val easing = FastOutSlowInEasing
        val fade = tween<Float>(durationMillis = ms, easing = easing)
        val slide = tween<IntOffset>(durationMillis = ms, easing = easing)
        val enterOffset = if (forward) slidePx else -slidePx
        val exitOffset = if (forward) -slidePx else slidePx
        return paperClip(
            fadeIn(fade) + slideInHorizontally(slide) { enterOffset },
            fadeOut(fade) + slideOutHorizontally(slide) { exitOffset },
        )
    }

    fun pagePush(ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val easing = FastOutSlowInEasing
        val fade = tween<Float>(durationMillis = ms, easing = easing)
        val slide = tween<IntOffset>(durationMillis = ms, easing = easing)
        return paperClip(
            fadeIn(fade) + slideInHorizontally(slide) { slidePx },
            fadeOut(fade) + slideOutHorizontally(slide) { -slidePx / 2 },
        )
    }

    fun pagePop(ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val easing = FastOutSlowInEasing
        val fade = tween<Float>(durationMillis = ms, easing = easing)
        val slide = tween<IntOffset>(durationMillis = ms, easing = easing)
        return paperClip(
            fadeIn(fade) + slideInHorizontally(slide) { -slidePx },
            fadeOut(fade) + slideOutHorizontally(slide) { slidePx },
        )
    }

    fun crossfade(ms: Int): ContentTransform {
        if (ms <= 0) return none()
        val fade = tween<Float>(durationMillis = ms, easing = FastOutSlowInEasing)
        return paperClip(fadeIn(fade), fadeOut(fade))
    }
}