package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageZoomMatrixMathTest {
    private val viewW = 400f
    private val viewH = 600f
    private val imageW = 800f
    private val imageH = 1200f

    @Test
    fun clampScaleWithinBounds() {
        assertEquals(1f, ImageZoomMatrixMath.clampScale(0.4f), 0.001f)
        assertEquals(5f, ImageZoomMatrixMath.clampScale(9f), 0.001f)
        assertEquals(2.2f, ImageZoomMatrixMath.clampScale(2.2f), 0.001f)
    }

    @Test
    fun clampTranslationLocksCenterAtUnitZoom() {
        val (x, y) = ImageZoomMatrixMath.clampTranslation(42f, -12f, viewW, viewH, imageW, imageH, 1f)
        val fit = ImageZoomMatrixMath.fitCenterState(viewW, viewH, imageW, imageH)
        assertEquals(fit.translateX, x, 0.5f)
        assertEquals(fit.translateY, y, 0.5f)
    }

    @Test
    fun clampTranslationPreventsBlankEdgesWhenZoomed() {
        val fit = ImageZoomMatrixMath.fitCenterState(viewW, viewH, imageW, imageH)
        val scale = fit.scale * 2.5f
        val (x, y) = ImageZoomMatrixMath.clampTranslation(999f, -999f, viewW, viewH, imageW, imageH, scale)
        val (maxX, maxY) = ImageZoomMatrixMath.maxTranslation(viewW, viewH, imageW, imageH, scale)
        assertTrue(x <= maxX + 0.5f)
        assertTrue(x >= -maxX - 0.5f)
        assertTrue(y <= maxY + 0.5f)
        assertTrue(y >= -maxY - 0.5f)
    }

    @Test
    fun pinchArbitrationBlocksParentImmediately() {
        assertTrue(ImageZoomMatrixMath.shouldBlockParentIntercept(ImageZoomMatrixMath.MIN_SCALE, 2))
        assertTrue(
            ImageZoomMatrixMath.shouldReleaseHorizontalToParent(
                ImageZoomMatrixMath.MIN_SCALE,
                0f,
                -1f,
                viewW,
                imageW * fitCenterScale(),
            ),
        )
    }

    private fun fitCenterScale() = ImageZoomMatrixMath.fitCenterState(viewW, viewH, imageW, imageH).scale

    @Test
    fun edgeReleaseLogicForPager() {
        val fit = ImageZoomMatrixMath.fitCenterState(viewW, viewH, imageW, imageH)
        val scale = 2f
        val (maxX, _) = ImageZoomMatrixMath.maxTranslation(viewW, viewH, imageW, imageH, fit.scale * scale)
        assertTrue(
            ImageZoomMatrixMath.shouldReleaseHorizontalToParent(
                scale,
                maxX,
                2f,
                viewW,
                imageW * fit.scale,
            ),
        )
        assertFalse(
            ImageZoomMatrixMath.shouldReleaseHorizontalToParent(
                scale,
                0f,
                2f,
                viewW,
                imageW * fit.scale,
            ),
        )
    }
}