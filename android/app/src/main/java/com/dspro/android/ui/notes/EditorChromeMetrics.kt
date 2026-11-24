package com.dspro.android.ui.notes

import androidx.compose.ui.unit.IntOffset
import kotlin.math.abs

internal class EditorChromeMetrics {
    var editorOrigin: IntOffset = IntOffset.Zero
    var navChromeBottomInWindow: Float = 0f
    var headerBottomInWindow: Float = 0f
    var bottomChromeTopInWindow: Float = Float.MAX_VALUE
    var editorViewportInWindow: androidx.compose.ui.geometry.Rect? = null

    fun assignNavChromeBottom(bottom: Float) {
        if (abs(navChromeBottomInWindow - bottom) >= 1f) {
            navChromeBottomInWindow = bottom
        }
    }

    fun assignHeaderBottom(bottom: Float) {
        if (abs(headerBottomInWindow - bottom) >= 1f) {
            headerBottomInWindow = bottom
        }
    }

    fun assignBottomChromeTop(top: Float) {
        if (abs(bottomChromeTopInWindow - top) >= 1f) {
            bottomChromeTopInWindow = top
        }
    }
}