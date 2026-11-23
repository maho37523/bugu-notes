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

    enum class CapsuleVerticalPlacement { Above, Below, InsideTop }

    data class CapsuleWindowPlacement(
        val leftPx: Float,
        val topPx: Float,
        val mode: CapsuleVerticalPlacement,
    )

    fun capsuleWindowPlacement(
        imageWindow: Rect,
        toolbarWidthPx: Float,
        toolbarHeightPx: Float,
        viewportTopPx: Float,
        viewportBottomPx: Float,
        flowWidthPx: Float,
        edgePaddingPx: Float,
        gapPx: Float,
        insideInsetPx: Float,
    ): CapsuleWindowPlacement {
        val centerX = imageWindow.left + imageWindow.width / 2f
        val left = toolbarLeftPx(centerX, toolbarWidthPx, flowWidthPx, edgePaddingPx)
        val aboveTop = imageWindow.top - gapPx - toolbarHeightPx
        val belowTop = imageWindow.bottom + gapPx
        val fitsAbove = aboveTop >= viewportTopPx
        val fitsBelow = belowTop + toolbarHeightPx <= viewportBottomPx
        val top = when {
            fitsAbove -> aboveTop
            fitsBelow -> belowTop
            else -> imageWindow.top + insideInsetPx
        }
        val mode = when {
            fitsAbove -> CapsuleVerticalPlacement.Above
            fitsBelow -> CapsuleVerticalPlacement.Below
            else -> CapsuleVerticalPlacement.InsideTop
        }
        return CapsuleWindowPlacement(left, top, mode)
    }

    fun blockStartDropLineY(
        blockTopInFlow: Float,
        firstLineTopInBlock: Float,
        gapAbovePx: Float,
        minYInFlow: Float,
    ): Float = (blockTopInFlow + firstLineTopInBlock - gapAbovePx).coerceAtLeast(minYInFlow)

    fun blockEndDropLineY(blockBottomInFlow: Float, gapBelowPx: Float): Float =
        blockBottomInFlow + gapBelowPx

    fun blockGapDropLineY(blockBottomInFlow: Float, nextBlockTopInFlow: Float): Float =
        (blockBottomInFlow + nextBlockTopInFlow) / 2f
}