package com.dspro.android.ui.notes

import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.PopupPositionProvider
import kotlin.math.roundToInt

/** Places popup content at absolute window coordinates without stacking on the anchor offset. */
internal class ImageBlockCapsulePopupPositionProvider(
    private val windowLeftPx: Float,
    private val windowTopPx: Float,
    private val edgePaddingPx: Float,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val minX = edgePaddingPx.roundToInt()
        val maxX = (windowSize.width - popupContentSize.width - edgePaddingPx).roundToInt()
            .coerceAtLeast(minX)
        val x = windowLeftPx.roundToInt().coerceIn(minX, maxX)
        val maxY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val y = windowTopPx.roundToInt().coerceIn(0, maxY)
        return IntOffset(x, y)
    }
}