package com.dspro.android.data.notes

import androidx.compose.ui.geometry.Rect
import kotlin.math.max

/** Pure layout math for floating image toolbar anchoring in the block-flow column. */
internal object ImageBlockFlowAnchor {
    fun toolbarLeftPx(
        imageCenterX: Float,
        toolbarWidthPx: Float,
        flowWidthPx: Float,
        edgePaddingPx: Float,
    ): Float {
        if (toolbarWidthPx <= 0f) return imageCenterX
        val maxLeft = max(edgePaddingPx, flowWidthPx - toolbarWidthPx - edgePaddingPx)
        return (imageCenterX - toolbarWidthPx / 2f).coerceIn(edgePaddingPx, maxLeft)
    }

    enum class CapsuleVerticalPlacement { Above, Below }

    data class CapsuleWindowPlacement(
        val leftPx: Float,
        val topPx: Float,
        val mode: CapsuleVerticalPlacement,
    )

    fun capsuleWindowPlacement(
        imageWindow: Rect,
        toolbarWidthPx: Float,
        toolbarHeightPx: Float,
        topChromeBottomInWindow: Float,
        bottomChromeTopInWindow: Float,
        flowWidthPx: Float,
        edgePaddingPx: Float,
        gapPx: Float,
        chromePaddingPx: Float,
    ): CapsuleWindowPlacement {
        val centerX = imageWindow.left + imageWindow.width / 2f
        val left = toolbarLeftPx(centerX, toolbarWidthPx, flowWidthPx, edgePaddingPx)
        val aboveTop = imageWindow.top - gapPx - toolbarHeightPx
        val belowTop = imageWindow.bottom + gapPx
        val fitsAbove = aboveTop >= topChromeBottomInWindow + chromePaddingPx
        val fitsBelow = belowTop + toolbarHeightPx <= bottomChromeTopInWindow - chromePaddingPx
        return when {
            fitsAbove -> CapsuleWindowPlacement(left, aboveTop, CapsuleVerticalPlacement.Above)
            fitsBelow -> CapsuleWindowPlacement(left, belowTop, CapsuleVerticalPlacement.Below)
            else -> {
                val preferAbove = (aboveTop - topChromeBottomInWindow) >= (bottomChromeTopInWindow - belowTop - toolbarHeightPx)
                if (preferAbove) {
                    CapsuleWindowPlacement(left, aboveTop.coerceAtLeast(topChromeBottomInWindow + chromePaddingPx), CapsuleVerticalPlacement.Above)
                } else {
                    CapsuleWindowPlacement(left, belowTop, CapsuleVerticalPlacement.Below)
                }
            }
        }
    }

    fun blockStartDropLineY(blockTopInFlow: Float, gapAbovePx: Float, minYInFlow: Float): Float =
        (blockTopInFlow - gapAbovePx).coerceAtLeast(minYInFlow)

    fun blockEndDropLineY(blockBottomInFlow: Float, gapBelowPx: Float): Float =
        blockBottomInFlow + gapBelowPx

    fun blockGapDropLineY(blockBottomInFlow: Float, nextBlockTopInFlow: Float): Float =
        (blockBottomInFlow + nextBlockTopInFlow) / 2f
}