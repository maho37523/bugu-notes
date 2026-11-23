package com.dspro.android.ui

import android.provider.Settings
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.Color
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

@Immutable
data class PaperMotionSpec(
    val microMs: Int,
    val fastMs: Int,
    val standardMs: Int,
)

@Stable
class PaperMotionTokens(
    private val animatorScale: Float,
) {
    val spec = PaperMotionSpec(
        microMs = PaperMotionPolicy.resolveDurationMs(PaperMotionPolicy.MICRO_MS, animatorScale),
        fastMs = PaperMotionPolicy.resolveDurationMs(PaperMotionPolicy.FAST_MS, animatorScale),
        standardMs = PaperMotionPolicy.resolveDurationMs(PaperMotionPolicy.STANDARD_MS, animatorScale),
    )

    fun durationMs(token: Int): Int = PaperMotionPolicy.resolveDurationMs(token, animatorScale)

    fun floatSpec(token: Int): TweenSpec<Float> = tween(
        durationMillis = durationMs(token),
        easing = FastOutSlowInEasing,
    )

    fun colorSpec(token: Int): TweenSpec<Color> = tween(
        durationMillis = durationMs(token),
        easing = FastOutSlowInEasing,
    )

    fun crossfadeTransform(): ContentTransform {
        val ms = durationMs(PaperMotionPolicy.STANDARD_MS)
        if (ms <= 0) return EnterTransition.None togetherWith ExitTransition.None
        val easing = FastOutSlowInEasing
        return fadeIn(tween(durationMillis = ms, easing = easing)) togetherWith
            fadeOut(tween(durationMillis = ms, easing = easing))
    }
}

@Composable
fun rememberPaperMotionTokens(): PaperMotionTokens {
    val context = LocalContext.current
    val scale = remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f,
            )
        }.getOrDefault(1f)
    }
    return remember(scale) { PaperMotionTokens(scale) }
}

@Composable
fun Modifier.paperPressable(
    enabled: Boolean = true,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    hapticOnRelease: Boolean = false,
): Modifier {
    val motion = rememberPaperMotionTokens()
    val pressed by interactionSource.collectIsPressedAsState()
    val haptic = LocalHapticFeedback.current
    val target = if (enabled && pressed) PaperMotionPolicy.PRESS_SCALE else 1f
    val scale by animateFloatAsState(
        targetValue = PaperMotionPolicy.clampPressScale(target),
        animationSpec = motion.floatSpec(PaperMotionPolicy.MICRO_MS),
        label = "paperPressScale",
    )
    LaunchedEffect(pressed, hapticOnRelease) {
        if (hapticOnRelease && !pressed && enabled) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

@Composable
fun Modifier.paperAnimateContentSize(): Modifier {
    val motion = rememberPaperMotionTokens()
    if (motion.durationMs(PaperMotionPolicy.FAST_MS) <= 0) return this
    return animateContentSize(
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow,
        ),
    )
}

@Composable
fun paperFastVerticalExpand(): EnterTransition {
    val motion = rememberPaperMotionTokens()
    val ms = motion.durationMs(PaperMotionPolicy.FAST_MS)
    if (ms <= 0) return EnterTransition.None
    return expandVertically(
        animationSpec = tween(ms, easing = FastOutSlowInEasing),
        expandFrom = Alignment.Top,
    ) + fadeIn(tween(ms, easing = FastOutSlowInEasing))
}

@Composable
fun paperFastVerticalExpandFromBottom(): EnterTransition {
    val motion = rememberPaperMotionTokens()
    val ms = motion.durationMs(PaperMotionPolicy.FAST_MS)
    if (ms <= 0) return EnterTransition.None
    return expandVertically(
        animationSpec = tween(durationMillis = ms, easing = FastOutSlowInEasing),
        expandFrom = Alignment.Bottom,
    ) + fadeIn(tween(durationMillis = ms, easing = FastOutSlowInEasing))
}

@Composable
fun paperFastVerticalShrinkToBottom(): ExitTransition {
    val motion = rememberPaperMotionTokens()
    val ms = motion.durationMs(PaperMotionPolicy.FAST_MS)
    if (ms <= 0) return ExitTransition.None
    return shrinkVertically(
        animationSpec = tween(durationMillis = ms, easing = FastOutSlowInEasing),
        shrinkTowards = Alignment.Bottom,
    ) + fadeOut(tween(durationMillis = ms, easing = FastOutSlowInEasing))
}

@Composable
fun paperFastVerticalShrink(): ExitTransition {
    val motion = rememberPaperMotionTokens()
    val ms = motion.durationMs(PaperMotionPolicy.FAST_MS)
    if (ms <= 0) return ExitTransition.None
    return shrinkVertically(
        animationSpec = tween(ms, easing = FastOutSlowInEasing),
        shrinkTowards = Alignment.Top,
    ) + fadeOut(tween(ms, easing = FastOutSlowInEasing))
}

@Composable
fun paperTabTransitionSpec(
    forward: Boolean,
): AnimatedContentTransitionScope<Boolean>.() -> ContentTransform {
    val motion = rememberPaperMotionTokens()
    val density = LocalDensity.current
    val slidePx = with(density) { PaperMotionPolicy.SLIDE_DP.dp.roundToPx() }
    val ms = motion.durationMs(PaperMotionPolicy.STANDARD_MS)
    return {
        if (ms <= 0) {
            (EnterTransition.None togetherWith ExitTransition.None) using SizeTransform(clip = true)
        } else {
            val enterOffset = if (forward) slidePx else -slidePx
            val exitOffset = if (forward) -slidePx else slidePx
            (fadeIn(tween(ms, easing = FastOutSlowInEasing)) +
                slideInHorizontally(tween(ms, easing = FastOutSlowInEasing)) { enterOffset }) togetherWith
                (fadeOut(tween(ms, easing = FastOutSlowInEasing)) +
                    slideOutHorizontally(tween(ms, easing = FastOutSlowInEasing)) { exitOffset }) using
                SizeTransform(clip = true)
        }
    }
}

@Composable
fun paperPageTransitionSpec(
    forward: Boolean,
): AnimatedContentTransitionScope<String>.() -> ContentTransform {
    val motion = rememberPaperMotionTokens()
    val density = LocalDensity.current
    val slidePx = with(density) { PaperMotionPolicy.SLIDE_DP.dp.roundToPx() }
    val ms = motion.durationMs(PaperMotionPolicy.STANDARD_MS)
    return {
        if (ms <= 0) {
            (EnterTransition.None togetherWith ExitTransition.None) using SizeTransform(clip = true)
        } else {
            val enterOffset = if (forward) slidePx / 2 else -slidePx / 2
            val exitOffset = if (forward) -slidePx / 2 else slidePx / 2
            (fadeIn(tween(ms, easing = FastOutSlowInEasing)) +
                slideInHorizontally(tween(ms, easing = FastOutSlowInEasing)) { enterOffset }) togetherWith
                (fadeOut(tween(ms, easing = FastOutSlowInEasing)) +
                    slideOutHorizontally(tween(ms, easing = FastOutSlowInEasing)) { exitOffset }) using
                SizeTransform(clip = true)
        }
    }
}

@Composable
fun rememberChaosCardTransitionSpec(): AnimatedContentTransitionScope<DistillStageKey>.() -> ContentTransform {
    val motion = rememberPaperMotionTokens()
    val ms = motion.durationMs(PaperMotionPolicy.STANDARD_MS)
    val drift = with(LocalDensity.current) { 4.dp.roundToPx() }
    return remember(ms, drift) {
        {
            if (ms <= 0) {
                (EnterTransition.None togetherWith ExitTransition.None) using SizeTransform(clip = true)
            } else {
                val fade = tween<Float>(durationMillis = ms, easing = FastOutSlowInEasing)
                val slide = tween<IntOffset>(durationMillis = ms, easing = FastOutSlowInEasing)
                (fadeIn(fade) + slideInVertically(slide) { drift }) togetherWith
                    (fadeOut(fade) + slideOutVertically(slide) { -drift }) using
                    SizeTransform(clip = true)
            }
        }
    }
}

@Composable
fun rememberAnimatedProgress(target: Float): Float {
    val motion = rememberPaperMotionTokens()
    val clamped = PaperMotionPolicy.clampProgress(target)
    return animateFloatAsState(
        targetValue = clamped,
        animationSpec = motion.floatSpec(PaperMotionPolicy.FAST_MS),
        label = "paperProgress",
    ).value
}

/** Stable key for black-hole card status regions. */
data class DistillStageKey(
    val active: Boolean,
    val needsAction: Boolean,
    val stageName: String,
)

@Composable
fun rememberLibraryWorkspaceTransitionSpec(
    forwardTab: Boolean,
): AnimatedContentTransitionScope<String>.() -> ContentTransform {
    val motion = rememberPaperMotionTokens()
    val density = LocalDensity.current
    val slidePx = with(density) { PaperMotionPolicy.SLIDE_DP.dp.roundToPx() }
    val ms = motion.durationMs(PaperMotionPolicy.STANDARD_MS)
    return remember(forwardTab, ms, slidePx) {
        {
            val tabSwitch = (initialState == "library" && targetState == "chaos") ||
                (initialState == "chaos" && targetState == "library")
            if (ms <= 0) {
                (EnterTransition.None togetherWith ExitTransition.None) using SizeTransform(clip = true)
            } else if (tabSwitch) {
                val forward = targetState == "chaos"
                val enterOffset = if (forward) slidePx else -slidePx
                val exitOffset = if (forward) -slidePx else slidePx
                val fade = tween<Float>(durationMillis = ms, easing = FastOutSlowInEasing)
                val slide = tween<IntOffset>(durationMillis = ms, easing = FastOutSlowInEasing)
                (fadeIn(fade) + slideInHorizontally(slide) { enterOffset }) togetherWith
                    (fadeOut(fade) + slideOutHorizontally(slide) { exitOffset }) using
                    SizeTransform(clip = true)
            } else {
                val enterOffset = if (forwardTab) slidePx / 2 else -slidePx / 2
                val exitOffset = if (forwardTab) -slidePx / 2 else slidePx / 2
                val fade = tween<Float>(durationMillis = ms, easing = FastOutSlowInEasing)
                val slide = tween<IntOffset>(durationMillis = ms, easing = FastOutSlowInEasing)
                (fadeIn(fade) + slideInHorizontally(slide) { enterOffset }) togetherWith
                    (fadeOut(fade) + slideOutHorizontally(slide) { exitOffset }) using
                    SizeTransform(clip = true)
            }
        }
    }
}