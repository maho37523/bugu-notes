package com.dspro.android.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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

private fun paperClip(enter: EnterTransition, exit: ExitTransition): ContentTransform =
    ContentTransform(enter, exit, sizeTransform = null)

internal object PaperContentTransforms {
    fun none(): ContentTransform = paperClip(EnterTransition.None, ExitTransition.None)

    fun tab(forward: Boolean, ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val fadeInSpec = tween<Float>(durationMillis = ms, easing = PaperEaseOut)
        val fadeOutSpec = tween<Float>(durationMillis = ms, easing = PaperEaseExit)
        val slideInSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseOut)
        val slideOutSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseExit)
        val enterOffset = if (forward) slidePx else -slidePx
        val exitOffset = if (forward) -slidePx else slidePx
        return paperClip(
            fadeIn(fadeInSpec) + slideInHorizontally(slideInSpec) { enterOffset },
            fadeOut(fadeOutSpec) + slideOutHorizontally(slideOutSpec) { exitOffset },
        )
    }

    fun pagePush(ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val fadeInSpec = tween<Float>(durationMillis = ms, easing = PaperEaseOut)
        val fadeOutSpec = tween<Float>(durationMillis = ms, easing = PaperEaseExit)
        val slideInSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseOut)
        val slideOutSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseExit)
        return paperClip(
            fadeIn(fadeInSpec) + slideInHorizontally(slideInSpec) { slidePx },
            fadeOut(fadeOutSpec) + slideOutHorizontally(slideOutSpec) { -slidePx / 2 },
        )
    }

    fun pagePop(ms: Int, slidePx: Int): ContentTransform {
        if (ms <= 0) return none()
        val fadeInSpec = tween<Float>(durationMillis = ms, easing = PaperEaseOut)
        val fadeOutSpec = tween<Float>(durationMillis = ms, easing = PaperEaseExit)
        val slideInSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseOut)
        val slideOutSpec = tween<IntOffset>(durationMillis = ms, easing = PaperEaseExit)
        return paperClip(
            fadeIn(fadeInSpec) + slideInHorizontally(slideInSpec) { -slidePx },
            fadeOut(fadeOutSpec) + slideOutHorizontally(slideOutSpec) { slidePx },
        )
    }

    fun crossfade(ms: Int): ContentTransform {
        if (ms <= 0) return none()
        val fadeInSpec = tween<Float>(durationMillis = ms, easing = PaperEaseOut)
        val fadeOutSpec = tween<Float>(durationMillis = ms, easing = PaperEaseExit)
        return paperClip(fadeIn(fadeInSpec), fadeOut(fadeOutSpec))
    }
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
                kind == TopTransitionKind.Crossfade -> PaperContentTransforms.crossfade(motion.durationMs(PaperMotionPolicy.FAST_MS))
                kind == TopTransitionKind.Pop -> PaperContentTransforms.pagePop(ms, slidePx)
                else -> PaperContentTransforms.pagePush(ms, slidePx)
            }
        }
    }
}

internal object PaperOverlayRouteLogic {
    fun isOverlayRoute(key: TopRouteKey): Boolean =
        key != TopRouteKey.Loading && key != TopRouteKey.Workspace

    fun baseLayerAlpha(overlayProgress: Float, overlayFullyVisible: Boolean): Float {
        val progress = PaperMotionPolicy.clampProgress(overlayProgress)
        return when {
            overlayFullyVisible && progress >= 0.999f -> 0f
            progress <= 0.001f -> 1f
            else -> 1f - 0.12f * progress
        }
    }

    fun baseLayerTranslationXDp(overlayProgress: Float): Float {
        val progress = PaperMotionPolicy.clampProgress(overlayProgress)
        return if (progress <= 0.001f || progress >= 0.999f) 0f else -14f * progress
    }

    fun shouldShowOverlayContent(overlayProgress: Float, routeIsOverlay: Boolean): Boolean =
        routeIsOverlay || overlayProgress > 0.001f

    fun overlayEnterAlpha(overlayProgress: Float): Float = PaperMotionPolicy.clampProgress(overlayProgress)

    fun overlayEnterTranslationX(slidePx: Float, overlayProgress: Float): Float =
        slidePx * (1f - PaperMotionPolicy.clampProgress(overlayProgress))

    fun shouldAwaitFrameBeforeAnimate(targetVisible: Boolean, currentProgress: Float, durationMs: Int): Boolean =
        targetVisible && currentProgress < 0.01f && durationMs > 0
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
            val density = LocalDensity.current
            val slidePx = with(density) { PaperMotionPolicy.SLIDE_DP.dp.toPx() }
            val routeIsOverlay = PaperOverlayRouteLogic.isOverlayRoute(route)
            val overlayProgress = remember { Animatable(if (routeIsOverlay) 1f else 0f) }
            val durationMs = motion.durationMs(PaperMotionPolicy.STANDARD_MS)
            var heldOverlay by remember { mutableStateOf<TopRouteKey?>(null) }
            LaunchedEffect(routeIsOverlay, route, durationMs) {
                if (routeIsOverlay) {
                    heldOverlay = route
                    overlayProgress.snapTo(0f)
                    when {
                        durationMs <= 0 -> overlayProgress.snapTo(1f)
                        PaperOverlayRouteLogic.shouldAwaitFrameBeforeAnimate(true, overlayProgress.value, durationMs) -> {
                            withFrameNanos { }
                            overlayProgress.animateTo(1f, tween(durationMs, easing = PaperEaseOut))
                        }
                        else -> overlayProgress.animateTo(1f, tween(durationMs, easing = PaperEaseOut))
                    }
                } else {
                    if (durationMs <= 0) overlayProgress.snapTo(0f)
                    else overlayProgress.animateTo(0f, tween(durationMs, easing = PaperEaseOut))
                }
            }
            LaunchedEffect(overlayProgress.value, routeIsOverlay) {
                if (!routeIsOverlay && overlayProgress.value <= 0.001f) heldOverlay = null
            }
            val progress = overlayProgress.value
            val showOverlay = PaperOverlayRouteLogic.shouldShowOverlayContent(progress, routeIsOverlay)
            val overlayKey = if (routeIsOverlay) route else heldOverlay
            val baseAlpha = PaperOverlayRouteLogic.baseLayerAlpha(progress, routeIsOverlay)
            val baseShiftPx = with(density) {
                PaperOverlayRouteLogic.baseLayerTranslationXDp(progress).dp.toPx()
            }
            val paperBackground = MaterialTheme.colorScheme.paperBackground
            Box(modifier) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            alpha = baseAlpha
                            translationX = baseShiftPx
                        },
                ) {
                    workspace()
                }
                if (showOverlay && progress in 0.001f..0.999f) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(paperBackground)
                            .pointerInput(progress) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Initial)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            },
                    )
                }
                if (showOverlay && overlayKey != null) {
                    val overlayAlpha = PaperOverlayRouteLogic.overlayEnterAlpha(progress)
                    val overlayShift = PaperOverlayRouteLogic.overlayEnterTranslationX(slidePx, progress)
                    Box(
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                alpha = overlayAlpha
                                translationX = overlayShift
                            }
                            .zIndex(2f),
                    ) {
                        overlay(overlayKey)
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
    val motion = rememberPaperMotionTokens()
    val slidePx = with(LocalDensity.current) { PaperMotionPolicy.SLIDE_DP.dp.toPx() }
    val tabIndexAnim = remember { Animatable(if (workspacePane == "chaos") 1f else 0f) }
    LaunchedEffect(workspacePane) {
        val tabDurationMs = motion.durationMs(PaperMotionPolicy.FAST_MS)
        val target = if (workspacePane == "chaos") 1f else 0f
        val coldMount = when (workspacePane) {
            "library" -> {
                val cold = !libraryAlive
                libraryAlive = true
                cold
            }
            "chaos" -> {
                val cold = !chaosAlive
                chaosAlive = true
                cold
            }
            else -> false
        }
        when {
            workspacePane != "library" && workspacePane != "chaos" -> Unit
            tabDurationMs <= 0 -> tabIndexAnim.snapTo(target)
            coldMount -> {
                withFrameNanos { }
                tabIndexAnim.animateTo(target, tween(tabDurationMs, easing = PaperEaseOut))
            }
            else -> tabIndexAnim.animateTo(target, tween(tabDurationMs, easing = PaperEaseOut))
        }
    }
    val tabIndex = tabIndexAnim.value
    val libraryActive = workspacePane == "library"
    val chaosActive = workspacePane == "chaos"
    val dualTabs = libraryAlive && chaosAlive
    Box(modifier) {
        when (workspacePane) {
            "trash" -> trashContent()
            "archive" -> libraryContent()
            else -> {
                if (libraryAlive) {
                    WorkspaceTabLayer(
                        active = libraryActive,
                        dualTabs = dualTabs,
                        tabIndex = tabIndex,
                        fromRight = false,
                        slidePx = slidePx,
                        content = libraryContent,
                    )
                }
                if (chaosAlive) {
                    WorkspaceTabLayer(
                        active = chaosActive,
                        dualTabs = dualTabs,
                        tabIndex = tabIndex,
                        fromRight = true,
                        slidePx = slidePx,
                        content = chaosContent,
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceTabLayer(
    active: Boolean,
    dualTabs: Boolean,
    tabIndex: Float,
    fromRight: Boolean,
    slidePx: Float,
    content: @Composable () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .zIndex(if (active) 1f else 0f)
            .graphicsLayer {
                if (!dualTabs || (!active && tabIndex <= 0.001f && fromRight)) {
                    alpha = if (active) 1f else 0f
                    translationX = 0f
                } else if (fromRight) {
                    translationX = slidePx * (1f - tabIndex)
                    alpha = tabIndex.coerceIn(0f, 1f)
                    if (!active && tabIndex >= 0.999f) alpha = 0f
                } else {
                    translationX = -slidePx * tabIndex
                    alpha = (1f - 0.12f * tabIndex).coerceIn(0f, 1f)
                    if (!active && tabIndex >= 0.999f) alpha = 0f
                }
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