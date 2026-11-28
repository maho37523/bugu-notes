package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryZoomMathTest {
    @Test
    fun clampScaleWithinRange() {
        assertEquals(1f, GalleryZoomMath.clampScale(0.2f), 0.001f)
        assertEquals(4f, GalleryZoomMath.clampScale(9f), 0.001f)
        assertEquals(2f, GalleryZoomMath.clampScale(2f), 0.001f)
    }

    @Test
    fun panClampingForNormalAndTallAspect() {
        val normalMaxX = GalleryZoomMath.maxOffset(1080f, 900f, 2f)
        val tallMaxY = GalleryZoomMath.maxOffset(2400f, 12000f, 2f)
        val (x, y) = GalleryZoomMath.clampPan(5000f, 15_000f, 1080f, 2400f, 900f, 12000f, 2f)
        assertEquals(normalMaxX, x, 0.5f)
        assertEquals(tallMaxY, y, 0.5f)
        val (ux, uy) = GalleryZoomMath.offsetsAtUnitScale()
        assertEquals(0f, ux, 0.001f)
        assertEquals(0f, uy, 0.001f)
    }

    @Test
    fun focalZoomKeepsAnchorStable() {
        val viewportW = 1000f
        val viewportH = 800f
        val focalX = 300f
        val focalY = 200f
        val (ox, oy) = GalleryZoomMath.zoomAroundFocal(
            oldScale = 1f,
            newScale = 2.5f,
            offsetX = 0f,
            offsetY = 0f,
            focalX = focalX,
            focalY = focalY,
            viewportCenterX = viewportW / 2f,
            viewportCenterY = viewportH / 2f,
        )
        val (ox2, oy2) = GalleryZoomMath.zoomAroundFocal(
            oldScale = 2.5f,
            newScale = 1f,
            offsetX = ox,
            offsetY = oy,
            focalX = focalX,
            focalY = focalY,
            viewportCenterX = viewportW / 2f,
            viewportCenterY = viewportH / 2f,
        )
        assertEquals(0f, ox2, 0.5f)
        assertEquals(0f, oy2, 0.5f)
    }

    @Test
    fun doubleTapToggleScale() {
        assertEquals(GalleryZoomMath.DOUBLE_TAP_SCALE, GalleryZoomMath.toggleDoubleTapScale(1f), 0.001f)
        assertEquals(GalleryZoomMath.MIN_SCALE, GalleryZoomMath.toggleDoubleTapScale(2.5f), 0.001f)
    }

    @Test
    fun gestureArbitration() {
        assertEquals(
            GalleryZoomMath.PointerArbitration.NONE,
            GalleryZoomMath.arbitratePointer(pointerCount = 1, scale = 1f),
        )
        assertEquals(
            GalleryZoomMath.PointerArbitration.SINGLE_FINGER_PAN,
            GalleryZoomMath.arbitratePointer(pointerCount = 1, scale = 1.5f),
        )
        assertEquals(
            GalleryZoomMath.PointerArbitration.MULTI_FINGER_TRANSFORM,
            GalleryZoomMath.arbitratePointer(pointerCount = 2, scale = 1f),
        )
        assertFalse(GalleryZoomMath.shouldConsumeSingleFinger(1f))
        assertTrue(GalleryZoomMath.shouldConsumeSingleFinger(1.2f))
        assertTrue(GalleryZoomMath.shouldConsumeMultiFinger())
    }

    @Test
    fun pageChangeResetsZoom() {
        val reset = GalleryZoomMath.resetOnPageChange()
        assertEquals(1f, reset.scale, 0.001f)
        assertEquals(0f, reset.offsetX, 0.001f)
        assertEquals(0f, reset.offsetY, 0.001f)
    }
}