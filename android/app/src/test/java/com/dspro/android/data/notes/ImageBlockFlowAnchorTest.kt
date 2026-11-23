package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Test

class ImageBlockFlowAnchorTest {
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