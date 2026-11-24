package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageBlockFlowAnchorTest {
    @Test
    fun startDropLineSitsAboveBlockTop() {
        val blockTop = 48f
        val y = ImageBlockFlowAnchor.blockStartDropLineY(blockTop, gapAbovePx = 6f, minYInFlow = 2f)
        assertEquals(42f, y, 0.01f)
        assertTrue(y < blockTop)
    }

    @Test
    fun capsuleFlipsBelowWhenMetaChromeBlocksAbove() {
        val imageWindow = androidx.compose.ui.geometry.Rect(40f, 118f, 340f, 420f)
        val placement = ImageBlockFlowAnchor.capsuleWindowPlacement(
            imageWindow = imageWindow,
            toolbarWidthPx = 180f,
            toolbarHeightPx = 38f,
            topChromeBottomInWindow = 110f,
            bottomChromeTopInWindow = 900f,
            flowWidthPx = 400f,
            edgePaddingPx = 12f,
            gapPx = 8f,
            chromePaddingPx = 4f,
        )
        assertEquals(ImageBlockFlowAnchor.CapsuleVerticalPlacement.Below, placement.mode)
        assertEquals(imageWindow.bottom + 8f, placement.topPx, 0.01f)
    }

    @Test
    fun capsuleEmbeddedTopRespectsMetaChromeWhenNeitherSideFits() {
        val imageWindow = androidx.compose.ui.geometry.Rect(40f, 112f, 340f, 500f)
        val topChrome = 110f
        val chromePad = 4f
        val placement = ImageBlockFlowAnchor.capsuleWindowPlacement(
            imageWindow = imageWindow,
            toolbarWidthPx = 180f,
            toolbarHeightPx = 38f,
            topChromeBottomInWindow = topChrome,
            bottomChromeTopInWindow = 150f,
            flowWidthPx = 400f,
            edgePaddingPx = 12f,
            gapPx = 8f,
            chromePaddingPx = chromePad,
        )
        assertTrue(placement.topPx >= topChrome + chromePad - 0.01f)
    }

    @Test
    fun capsuleAboveFirstBodyImageWhenOnlyNavBarIsTopInset() {
        val imageWindow = androidx.compose.ui.geometry.Rect(40f, 140f, 340f, 440f)
        val navChromeBottom = 88f
        val gapPx = 8f
        val toolbarHeightPx = 38f
        val placement = ImageBlockFlowAnchor.capsuleWindowPlacement(
            imageWindow = imageWindow,
            toolbarWidthPx = 180f,
            toolbarHeightPx = toolbarHeightPx,
            topChromeBottomInWindow = navChromeBottom,
            bottomChromeTopInWindow = 900f,
            flowWidthPx = 400f,
            edgePaddingPx = 12f,
            gapPx = gapPx,
            chromePaddingPx = 4f,
        )
        assertEquals(ImageBlockFlowAnchor.CapsuleVerticalPlacement.Above, placement.mode)
        assertEquals(imageWindow.top - gapPx - toolbarHeightPx, placement.topPx, 0.01f)
        assertTrue(placement.topPx + toolbarHeightPx <= imageWindow.top)
    }

    @Test
    fun capsuleAboveImageWhenTitleChromeLeavesRoomInWindow() {
        val imageWindow = androidx.compose.ui.geometry.Rect(40f, 220f, 340f, 520f)
        val placement = ImageBlockFlowAnchor.capsuleWindowPlacement(
            imageWindow = imageWindow,
            toolbarWidthPx = 200f,
            toolbarHeightPx = 38f,
            topChromeBottomInWindow = 110f,
            bottomChromeTopInWindow = 900f,
            flowWidthPx = 400f,
            edgePaddingPx = 12f,
            gapPx = 8f,
            chromePaddingPx = 4f,
        )
        assertEquals(ImageBlockFlowAnchor.CapsuleVerticalPlacement.Above, placement.mode)
        assertTrue(placement.topPx + 38f <= imageWindow.top - 8f + 0.5f)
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