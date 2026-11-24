package com.dspro.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Alignment
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay

val PaperEaseOut = CubicBezierEasing(0.2f, 0f, 0f, 1f)
val PaperEaseExit = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

val LocalOverlayTransitionSettled = compositionLocalOf { true }

private fun paperClip(enter: EnterTransition, exit: ExitTransition): ContentTransform =
    ContentTransform(enter, exit, sizeTransform = null)

internal object PaperContentTransforms {
    fun none(): ContentTransform = paperClip(EnterTransition.None, ExitTransition.None)

    fun overlaySlidePush(ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val slideInSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseOut)
        val slideOutSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseExit)
        return paperClip(
            slideInHorizontally(slideInSpec) { slidePx },
            slideOutHorizontally(slideOutSpec) { -slidePx / 2 },
        )
    }

    fun overlaySlidePop(ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val slideInSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseOut)
        val slideOutSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseExit)
        return paperClip(
            slideInHorizontally(slideInSpec) { -slidePx },
            slideOutHorizontally(slideOutSpec) { slidePx },
        )
    }

    fun tab(forward: Boolean, ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val slideInSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseOut)
        val slideOutSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseExit)
        val enterOffset = if (forward) slidePx else -slidePx
        val exitOffset = if (forward) -slidePx else slidePx
        return paperClip(
            slideInHorizontally(slideInSpec) { enterOffset },
            slideOutHorizontally(slideOutSpec) { exitOffset },
        )
    }

    fun pagePush(ms: Int, slidePx: Int) = overlaySlidePush(ms, slidePx)

    fun pagePop(ms: Int, slidePx: Int) = overlaySlidePop(ms, slidePx)
}

@Composable
private fun rememberPaperOverlayInnerSpec(
    forward: Boolean,
): AnimatedContentTransitionScope<TopRouteKey>.() -> ContentTransform {
    val motion = rememberPaperMotionTokens()
    val slidePx = with(LocalDensity.current) { PaperMotionPolicy.SLIDE_DP.dp.roundToPx() }
    return remember(forward, motion, slidePx) {
        {
            val ms = motion.durationMs(PaperMotionPolicy.STANDARD_MS)
            val kind = ScreenTransitionPolicy.transitionKind(initialState, targetState)
            when {
                ms <= 0 || initialState == targetState -> PaperContentTransforms.none()
                kind == TopTransitionKind.Pop -> PaperContentTransforms.overlaySlidePop(ms, slidePx)
                else -> PaperContentTransforms.overlaySlidePush(ms, slidePx)
            }
        }
    }
}

internal object PaperOverlayRouteLogic {
    fun isOverlayRoute(key: TopRouteKey): Boolean =
        key != TopRouteKey.Loading && key != TopRouteKey.Workspace

    fun baseLayerAlpha(overlayProgress: Float, overlayFullyVisible: Boolean): Float {
        val progress = PaperMotionPolicy.clampProgress(overlayProgress)
        return if (overlayFullyVisible && progress >= 0.999f) 0f else 1f
    }

    fun baseLayerTranslationXPx(viewWidthPx: Float, overlayProgress: Float): Float {
        val progress = PaperMotionPolicy.clampProgress(overlayProgress)
        return if (progress <= 0.001f) 0f else -viewWidthPx * 0.14f * progress
    }

    fun overlayTranslationXPx(viewWidthPx: Float, overlayProgress: Float): Float =
        viewWidthPx * (1f - PaperMotionPolicy.clampProgress(overlayProgress))

    fun overlayAlpha(@Suppress("UNUSED_PARAMETER") overlayProgress: Float): Float = 1f

    fun scrimAlpha(overlayProgress: Float): Float =
        0.08f * PaperMotionPolicy.clampProgress(overlayProgress)

    fun shouldAwaitFrameBeforePush(targetVisible: Boolean, currentProgress: Float, durationMs: Int): Boolean =
        targetVisible && currentProgress < 0.01f && durationMs > 0

    fun shouldAwaitFrameBeforeAnimate(targetVisible: Boolean, currentProgress: Float, durationMs: Int): Boolean =
        shouldAwaitFrameBeforePush(targetVisible, currentProgress, durationMs)
}

@Composable
internal fun PaperOverlayRouteHost(
    route: TopRouteKey,
    modifier: Modifier = Modifier,
    loading: @Composable () -> Unit,
    workspace: @Composable () -> Unit,
    overlay: @Composable (TopRouteKey) -> Unit,
) {
    when (route) {
        TopRouteKey.Loading -> loading()
        else -> {
            val motion = rememberPaperMotionTokens()
            val routeIsOverlay = PaperOverlayRouteLogic.isOverlayRoute(route)
            val pushDurationMs = motion.durationMs(PaperMotionPolicy.STANDARD_MS)
            val popDurationMs = motion.durationMs(PaperMotionPolicy.POP_MS)
            val overlayProgress = remember { Animatable(if (routeIsOverlay) 1f else 0f) }
            var mountedOverlay by remember { mutableStateOf<TopRouteKey?>(if (routeIsOverlay) route else null) }
            var overlaySettled by remember { mutableStateOf(!routeIsOverlay) }
            LaunchedEffect(routeIsOverlay, route, pushDurationMs, popDurationMs) {
                if (routeIsOverlay) {
                    mountedOverlay = route
                    overlaySettled = false
                    overlayProgress.snapTo(0f)
                    when {
                        pushDurationMs <= 0 -> overlayProgress.snapTo(1f)
                        PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, overlayProgress.value, pushDurationMs) -> {
                            withFrameNanos { }
                            overlayProgress.animateTo(1f, tween(pushDurationMs, easing = PaperEaseOut))
                        }
                        else -> overlayProgress.animateTo(1f, tween(pushDurationMs, easing = PaperEaseOut))
                    }
                    overlaySettled = true
                } else {
                    overlaySettled = false
                    when {
                        popDurationMs <= 0 -> overlayProgress.snapTo(0f)
                        else -> overlayProgress.animateTo(0f, tween(popDurationMs, easing = PaperEaseOut))
                    }
                    mountedOverlay = null
                    overlaySettled = true
                }
            }
            val scrimBase = MaterialTheme.colorScheme.scrim
            val edgeColor = MaterialTheme.colorScheme.outlineVariant
            val bottomImeBlocked = mountedOverlay != null
            Box(modifier) {
                CompositionLocalProvider(LocalBottomLayerImeBlocked provides bottomImeBlocked) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .then(
                                if (bottomImeBlocked) Modifier.consumeWindowInsets(WindowInsets.ime) else Modifier,
                            )
                            .graphicsLayer {
                                val progress = overlayProgress.value
                                alpha = PaperOverlayRouteLogic.baseLayerAlpha(progress, routeIsOverlay)
                                translationX = PaperOverlayRouteLogic.baseLayerTranslationXPx(size.width, progress)
                            },
                    ) {
                        key("workspace-shell") { workspace() }
                    }
                }
                if (mountedOverlay != null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer { alpha = PaperOverlayRouteLogic.scrimAlpha(overlayProgress.value) }
                            .background(scrimBase)
                            .pointerInput(mountedOverlay) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            },
                    )
                }
                mountedOverlay?.let { overlayKey ->
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val progress = overlayProgress.value
                                alpha = PaperOverlayRouteLogic.overlayAlpha(progress)
                                translationX = PaperOverlayRouteLogic.overlayTranslationXPx(size.width, progress)
                            }
                            .zIndex(2f),
                    ) {
                        CompositionLocalProvider(LocalOverlayTransitionSettled provides overlaySettled) {
                            overlay(overlayKey)
                        }
                        Box(
                            Modifier
                                .align(Alignment.CenterStart)
                                .width(0.5.dp)
                                .fillMaxHeight()
                                .background(edgeColor),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun WorkspaceTabHost(
    workspacePane: String,
    modifier: Modifier = Modifier,
    trashContent: @Composable () -> Unit,
    libraryContent: @Composable () -> Unit,
    chaosContent: @Composable () -> Unit,
) {
    var libraryAlive by rememberSaveable { mutableStateOf(workspacePane == "library") }
    var chaosAlive by rememberSaveable { mutableStateOf(workspacePane == "chaos") }
    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        delay(350)
        libraryAlive = true
        chaosAlive = true
    }
    val libraryActive = workspacePane == "library"
    val chaosActive = workspacePane == "chaos"
    Box(modifier) {
        when (workspacePane) {
            "trash" -> trashContent()
            "archive" -> libraryContent()
            else -> {
                if (libraryAlive) {
                    WorkspaceTabLayer(active = libraryActive, content = libraryContent)
                }
                if (chaosAlive) {
                    WorkspaceTabLayer(active = chaosActive, content = chaosContent)
                }
            }
        }
    }
}

@Composable
private fun WorkspaceTabLayer(
    active: Boolean,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(if (active) 1f else 0f)
            .graphicsLayer {
                alpha = if (active) 1f else 0f
                translationX = 0f
            }
            .then(
                if (!active) {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent(PointerEventPass.Initial)
                            }
                        }
                    }
                } else {
                    Modifier
                },
            ),
    ) {
        content()
    }
}

@Composable
internal fun PaperOverlayInnerHost(
    overlayRoute: TopRouteKey,
    modifier: Modifier = Modifier,
    content: @Composable (TopRouteKey) -> Unit,
) {
    var previous by remember { mutableStateOf<TopRouteKey?>(null) }
    val forward = remember(overlayRoute, previous) {
        when {
            previous == null -> true
            previous == overlayRoute -> true
            else -> ScreenTransitionPolicy.transitionKind(previous!!, overlayRoute) != TopTransitionKind.Pop
        }
    }
    LaunchedEffect(overlayRoute) { previous = overlayRoute }
    AnimatedContent(
        targetState = overlayRoute,
        modifier = modifier,
        transitionSpec = rememberPaperOverlayInnerSpec(forward),
        label = "overlayInner",
    ) { key ->
        content(key)
    }
}