package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageBlockFlowAnchorTest {
    @Test
    fun startDropLineSitsAboveFirstLineTop() {
        val blockTop = 48f
        val lineTop = 6f
        val y = ImageBlockFlowAnchor.blockStartDropLineY(blockTop, lineTop, gapAbovePx = 8f, minYInFlow = 2f)
        assertTrue(y < blockTop + lineTop)
        assertEquals(46f, y, 0.01f)
    }

    @Test
    fun endDropLineSitsBelowBlockBottom() {
        val y = ImageBlockFlowAnchor.blockEndDropLineY(blockBottomInFlow = 200f, gapBelowPx = 8f)
        assertEquals(208f, y, 0.01f)
        assertTrue(y > 200f)
    }
    @Test
    fun centersOnImageMidlineWhenFits() {
        val left = ImageBlockFlowAnchor.toolbarLeftPx(
            imageCenterX = 120f,
            toolbarWidthPx = 80f,
            flowWidthPx = 400f,
            edgePaddingPx = 12f,
        )
        assertEquals(80f, left, 0.01f)
    }

    @Test
    fun clampsRightAlignedImageOnNarrowScreen() {
        val left = ImageBlockFlowAnchor.toolbarLeftPx(
            imageCenterX = 380f,
            toolbarWidthPx = 100f,
            flowWidthPx = 400f,
            edgePaddingPx = 12f,
        )
        assertEquals(288f, left, 0.01f)
    }

    @Test
    fun clampsLeftAlignedImageAtSafeInset() {
        val left = ImageBlockFlowAnchor.toolbarLeftPx(
            imageCenterX = 20f,
            toolbarWidthPx = 96f,
            flowWidthPx = 400f,
            edgePaddingPx = 12f,
        )
        assertEquals(12f, left, 0.01f)
    }
}