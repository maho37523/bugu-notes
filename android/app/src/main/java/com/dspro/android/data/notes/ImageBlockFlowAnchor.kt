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
        val safeTop = topChromeBottomInWindow + chromePaddingPx
        val safeBottom = bottomChromeTopInWindow - chromePaddingPx
        val fitsAbove = aboveTop >= safeTop
        val fitsBelow = belowTop + toolbarHeightPx <= safeBottom
        if (fitsAbove) return CapsuleWindowPlacement(left, aboveTop, CapsuleVerticalPlacement.Above)
        if (fitsBelow) return CapsuleWindowPlacement(left, belowTop, CapsuleVerticalPlacement.Below)
        val embeddedTop = maxOf(imageWindow.top, safeTop)
        val fitsEmbedded = embeddedTop + toolbarHeightPx <= minOf(imageWindow.bottom, safeBottom)
        return when {
            fitsEmbedded -> CapsuleWindowPlacement(left, embeddedTop, CapsuleVerticalPlacement.Above)
            (safeBottom - belowTop - toolbarHeightPx) >= (safeTop - aboveTop) ->
                CapsuleWindowPlacement(left, belowTop.coerceAtMost(safeBottom - toolbarHeightPx), CapsuleVerticalPlacement.Below)
            else -> CapsuleWindowPlacement(left, maxOf(aboveTop, safeTop), CapsuleVerticalPlacement.Above)
        }
    }

    fun blockStartDropLineY(blockTopInFlow: Float, gapAbovePx: Float, minYInFlow: Float): Float =
        (blockTopInFlow - gapAbovePx).coerceAtLeast(minYInFlow)

    fun blockEndDropLineY(blockBottomInFlow: Float, gapBelowPx: Float): Float =
        blockBottomInFlow + gapBelowPx

    fun blockGapDropLineY(blockBottomInFlow: Float, nextBlockTopInFlow: Float): Float =
        (blockBottomInFlow + nextBlockTopInFlow) / 2f
}