package com.dspro.android.ui

import kotlin.math.roundToInt

/** JVM-testable motion tokens for restrained paper-feel UI. */
object PaperMotionPolicy {
    const val MICRO_MS = 100
    const val FAST_MS = 140
    const val STANDARD_MS = 190
    const val POP_MS = 160
    const val MAX_MS = 220

    const val PRESS_SCALE = 0.975f
    const val SLIDE_DP = 24f

    const val PROGRESS_MIN = 0f
    const val PROGRESS_MAX = 1f
    private const val SCALE_CLAMP_MIN = 0f
    private const val SCALE_CLAMP_MAX = 8f

    val standardDurationsMs: IntArray
        get() = intArrayOf(MICRO_MS, FAST_MS, STANDARD_MS)

    fun resolveDurationMs(baseMs: Int, animatorScale: Float): Int {
        if (baseMs <= 0) return 0
        if (!animatorScale.isFinite() || animatorScale <= SCALE_CLAMP_MIN) return 0
        val scale = animatorScale.coerceIn(SCALE_CLAMP_MIN, SCALE_CLAMP_MAX)
        return (baseMs * scale).roundToInt().coerceIn(1, MAX_MS)
    }

    fun clampPressScale(scale: Float): Float =
        when {
            !scale.isFinite() -> PRESS_SCALE
            scale < PRESS_SCALE -> PRESS_SCALE
            scale > 1f -> 1f
            else -> scale
        }

    fun clampProgress(progress: Float): Float = when {
        !progress.isFinite() -> PROGRESS_MIN
        progress < PROGRESS_MIN -> PROGRESS_MIN
        progress > PROGRESS_MAX -> PROGRESS_MAX
        else -> progress
    }

    fun progressFromPercent(percent: Int?): Float =
        clampProgress((percent ?: 0) / 100f)

    fun allTokensWithinBounds(): Boolean =
        standardDurationsMs.all { it in 1..MAX_MS } && PRESS_SCALE in 0f..1f
}