package com.dspro.android.media

internal object SoftSubtitleCoverage {
    fun usable(durationSeconds: Long, transcript: String): Boolean {
        val effective = DistillMediaRouting.effectiveCharCount(transcript)
        if (effective < VisualPrimaryPolicy.MIN_EFFECTIVE_CHARS) return false
        if (durationSeconds <= 0) return true
        return effective / (durationSeconds.coerceAtLeast(1) / 60.0) >= VisualPrimaryPolicy.MIN_CHARS_PER_MINUTE
    }
}