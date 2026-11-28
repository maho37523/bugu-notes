package com.dspro.android.ui

import com.dspro.android.ui.settings.WebSessionSnapshotCache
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
        assertEquals(190, PaperMotionPolicy.resolveDurationMs(190, 1f))
        assertEquals(220, PaperMotionPolicy.resolveDurationMs(300, 1f))
        assertEquals(220, PaperMotionPolicy.resolveDurationMs(100, 8f))
        assertEquals(0, PaperMotionPolicy.resolveDurationMs(100, Float.NaN))
    }

    @Test
    fun motionTokensStayCommerciallyRestrained() {
        assertEquals(100, PaperMotionPolicy.MICRO_MS)
        assertEquals(140, PaperMotionPolicy.FAST_MS)
        assertEquals(190, PaperMotionPolicy.STANDARD_MS)
        assertEquals(160, PaperMotionPolicy.POP_MS)
        assertEquals(220, PaperMotionPolicy.MAX_MS)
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
    fun shouldAwaitFrameBeforePushOnlyOnColdOverlayPush() {
        assertTrue(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, 0f, 190))
        assertTrue(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, 0.009f, 140))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(false, 0f, 190))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, 0.02f, 190))
        assertFalse(PaperOverlayRouteLogic.shouldAwaitFrameBeforePush(true, 0f, 0))
    }

    @Test
    fun webSessionSnapshotCacheDefaultsWithoutCookieManager() {
        WebSessionSnapshotCache.resetForTest()
        val snapshot = WebSessionSnapshotCache.current()
        assertEquals(3, snapshot.size)
        snapshot.values.forEach { assertFalse(it) }
        WebSessionSnapshotCache.update(snapshot + (com.dspro.android.network.SocialPlatform.BILIBILI to true))
        assertTrue(WebSessionSnapshotCache.current()[com.dspro.android.network.SocialPlatform.BILIBILI] == true)
        WebSessionSnapshotCache.resetForTest()
        assertFalse(WebSessionSnapshotCache.current().values.any { it })
    }

    @Test
    fun animatorScaleCacheResetForTest() {
        AnimatorScaleCache.resetForTest()
        AnimatorScaleCache.resetForTest()
    }
}