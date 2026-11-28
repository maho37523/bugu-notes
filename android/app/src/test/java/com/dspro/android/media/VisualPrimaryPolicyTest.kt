package com.dspro.android.media

import org.junit.Assert.*
import org.junit.Test

class VisualPrimaryPolicyTest {
    @Test
    fun routingRespectsSpeechDensityAndDuration() {
        val dense = "口播".repeat(90)
        assertFalse(VisualPrimaryPolicy.shouldUseVisualPrimary(60, dense))
        assertTrue(VisualPrimaryPolicy.shouldUseVisualPrimary(45, "嗯嗯好的"))
        assertTrue(VisualPrimaryPolicy.shouldUseVisualPrimary(45, ""))
        assertFalse(VisualPrimaryPolicy.shouldUseVisualPrimary(900, ""))
    }


    @Test
    fun framePlanRespectsMarginsCapsAndMonotonicity() {
        val fiveSec = VisualPrimaryPolicy.planFrameTimestampsMs(5_000)
        assertTrue(fiveSec.size in VisualPrimaryPolicy.MIN_FRAMES..VisualPrimaryPolicy.MAX_FRAMES)
        assertTrue(fiveSec.first() >= VisualPrimaryPolicy.EDGE_MARGIN_MS)

        val minute = VisualPrimaryPolicy.planFrameTimestampsMs(60_000)
        assertTrue(minute.size in 8..16)
        assertTrue(minute.zipWithNext().all { (left, right) -> right > left })
        assertTrue(minute.last() <= 60_000 - VisualPrimaryPolicy.EDGE_MARGIN_MS)

        val eightMinutes = VisualPrimaryPolicy.planFrameTimestampsMs(480_000)
        assertEquals(VisualPrimaryPolicy.MAX_FRAMES, eightMinutes.size)
    }
}