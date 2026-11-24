package com.dspro.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperMotionPolicyTest {
    @Test
    fun standardDurationsStayWithinRestrainedWindow() {
        PaperMotionPolicy.standardDurationsMs.forEach { ms ->
            assertTrue("$ms should be <= ${PaperMotionPolicy.MAX_MS}", ms in 1..PaperMotionPolicy.MAX_MS)
        }
        assertTrue(PaperMotionPolicy.allTokensWithinBounds())
    }

    @Test
    fun resolveDurationMsHonorsAnimatorScale() {
        assertEquals(0, PaperMotionPolicy.resolveDurationMs(PaperMotionPolicy.STANDARD_MS, 0f))
        assertEquals(0, PaperMotionPolicy.resolveDurationMs(PaperMotionPolicy.STANDARD_MS, -1f))
        assertEquals(0, PaperMotionPolicy.resolveDurationMs(0, 1f))
        assertEquals(220, PaperMotionPolicy.resolveDurationMs(220, 1f))
        assertEquals(260, PaperMotionPolicy.resolveDurationMs(300, 1f))
        assertEquals(260, PaperMotionPolicy.resolveDurationMs(100, 8f))
        assertEquals(0, PaperMotionPolicy.resolveDurationMs(100, Float.NaN))
    }

    @Test
    fun motionTokensStayCommerciallyRestrained() {
        assertEquals(120, PaperMotionPolicy.MICRO_MS)
        assertEquals(160, PaperMotionPolicy.FAST_MS)
        assertEquals(220, PaperMotionPolicy.STANDARD_MS)
        assertEquals(24f, PaperMotionPolicy.SLIDE_DP, 0.001f)
    }

    @Test
    fun clampPressScaleAndProgress() {
        assertEquals(PaperMotionPolicy.PRESS_SCALE, PaperMotionPolicy.clampPressScale(0.5f), 0.001f)
        assertEquals(1f, PaperMotionPolicy.clampPressScale(1.1f), 0.001f)
        assertEquals(PaperMotionPolicy.PRESS_SCALE, PaperMotionPolicy.clampPressScale(Float.NaN), 0.001f)

        assertEquals(0f, PaperMotionPolicy.clampProgress(-0.2f), 0.001f)
        assertEquals(1f, PaperMotionPolicy.clampProgress(1.5f), 0.001f)
        assertEquals(0f, PaperMotionPolicy.clampProgress(Float.NaN), 0.001f)
        assertEquals(0.42f, PaperMotionPolicy.progressFromPercent(42), 0.001f)
        assertEquals(0f, PaperMotionPolicy.progressFromPercent(null), 0.001f)
    }

    @Test
    fun shouldAwaitFrameBeforeAnimateOnlyOnColdOverlayPush() {
        assertTrue(PaperOverlayRouteLogic.shouldAwaitFrameBeforeAnimate(true, 0f, 220))
        assertTrue(PaperOverlayRouteLogic.shouldAwaitFrameBeforeAnimate(true, 0.009f, 160))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforeAnimate(false, 0f, 220))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforeAnimate(true, 0.02f, 220))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforeAnimate(true, 0f, 0))
    }

    @Test
    fun animatorScaleCacheResetForTest() {
        AnimatorScaleCache.resetForTest()
        AnimatorScaleCache.resetForTest()
    }
}