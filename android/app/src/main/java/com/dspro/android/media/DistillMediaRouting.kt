package com.dspro.android.media

internal enum class DistillMediaRoute { TranscriptPrimary, VisualPrimary }

internal object DistillMediaRouting {
    fun effectiveCharCount(transcript: String): Int = VisualPrimaryPolicy.effectiveCharCount(transcript)

    fun route(durationSeconds: Long, transcript: String): DistillMediaRoute =
        if (VisualPrimaryPolicy.shouldUseVisualPrimary(durationSeconds, transcript)) {
            DistillMediaRoute.VisualPrimary
        } else {
            DistillMediaRoute.TranscriptPrimary
        }
}