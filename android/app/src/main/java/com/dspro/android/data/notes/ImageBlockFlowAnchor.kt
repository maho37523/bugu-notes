package com.dspro.android.data.notes

import kotlin.math.max
import kotlin.math.min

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
}