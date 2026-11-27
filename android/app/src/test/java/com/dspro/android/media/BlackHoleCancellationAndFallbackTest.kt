package com.dspro.android.media

import org.junit.Assert.assertEquals
import org.junit.Test

class BlackHoleCancellationAndFallbackTest {
    @Test
    fun lowSpeechRoutesToVisualPrimary() {
        assertEquals(DistillMediaRoute.VisualPrimary, DistillMediaRouting.route(45, ""))
        assertEquals(DistillMediaRoute.VisualPrimary, DistillMediaRouting.route(45, "嗯嗯好的"))
        assertEquals(
            DistillMediaRoute.TranscriptPrimary,
            DistillMediaRouting.route(45, "这是一段足够长的口播逐字稿正文，用于验证转写主路由不会被错误降级。"),
        )
    }

    @Test
    fun audioTrackMissingFallsBackToVisualPrimary() {
        assertEquals(DistillMediaRoute.VisualPrimary, DistillMediaRouting.route(30, ""))
    }

}