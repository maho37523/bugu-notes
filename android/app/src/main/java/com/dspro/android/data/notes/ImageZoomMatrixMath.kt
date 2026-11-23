package com.dspro.android.data.notes

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure matrix math for [com.dspro.android.ui.components.ZoomableImageView] (no Android deps).
 */
internal object ImageZoomMatrixMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 5f
    const val DOUBLE_TAP_HIGH = 2.5f
    const val ZOOM_ACTIVE_EPSILON = 0.01f

    fun clampScale(scale: Float): Float = scale.coerceIn(MIN_SCALE, MAX_SCALE)

    fun fitCenterScale(viewWidth: Float, viewHeight: Float, imageWidth: Float, imageHeight: Float): Float {
        if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0f || imageHeight <= 0f) return MIN_SCALE
        return min(viewWidth / imageWidth, viewHeight / imageHeight)
    }

    data class FitState(val scale: Float, val translateX: Float, val translateY: Float)

    fun fitCenterState(viewWidth: Float, viewHeight: Float, imageWidth: Float, imageHeight: Float): FitState {
        val scale = fitCenterScale(viewWidth, viewHeight, imageWidth, imageHeight)
        val scaledW = imageWidth * scale
        val scaledH = imageHeight * scale
        val tx = (viewWidth - scaledW) / 2f
        val ty = (viewHeight - scaledH) / 2f
        return FitState(scale, tx, ty)
    }

    fun maxTranslation(viewWidth: Float, viewHeight: Float, imageWidth: Float, imageHeight: Float, scale: Float): Pair<Float, Float> {
        val scaledW = imageWidth * scale
        val scaledH = imageHeight * scale
        val maxX = max(0f, (scaledW - viewWidth) / 2f)
        val maxY = max(0f, (scaledH - viewHeight) / 2f)
        return maxX to maxY
    }

    fun clampTranslation(
        translateX: Float,
        translateY: Float,
        viewWidth: Float,
        viewHeight: Float,
        imageWidth: Float,
        imageHeight: Float,
        scale: Float,
    ): Pair<Float, Float> {
        if (scale <= MIN_SCALE + ZOOM_ACTIVE_EPSILON) {
            val fit = fitCenterState(viewWidth, viewHeight, imageWidth, imageHeight)
            return fit.translateX to fit.translateY
        }
        val (maxX, maxY) = maxTranslation(viewWidth, viewHeight, imageWidth, imageHeight, scale)
        return translateX.coerceIn(-maxX, maxX) to translateY.coerceIn(-maxY, maxY)
    }

    /**
     * Scale about a focal point in view coordinates while preserving that point under the finger.
     */
    fun scaleAboutFocal(
        oldScale: Float,
        newScale: Float,
        translateX: Float,
        translateY: Float,
        focalX: Float,
        focalY: Float,
        viewCenterX: Float,
        viewCenterY: Float,
    ): Pair<Float, Float> {
        if (abs(newScale - oldScale) < 1e-5f) return translateX to translateY
        val ratio = newScale / oldScale.coerceAtLeast(MIN_SCALE)
        val dx = focalX - viewCenterX
        val dy = focalY - viewCenterY
        val newX = (translateX + dx) * ratio - dx
        val newY = (translateY + dy) * ratio - dy
        return newX to newY
    }

    fun toggleDoubleTapScale(current: Float): Float =
        if (current > MIN_SCALE + ZOOM_ACTIVE_EPSILON) MIN_SCALE else DOUBLE_TAP_HIGH

    fun atLeftEdge(translateX: Float, maxX: Float, epsilon: Float = 1f): Boolean =
        translateX >= maxX - epsilon

    fun atRightEdge(translateX: Float, maxX: Float, epsilon: Float = 1f): Boolean =
        translateX <= -maxX + epsilon

    /**
     * When zoomed and dragging further toward an edge (positive [panDeltaX] = content follows finger left),
     * returns true if pager may take over horizontal scroll.
     */
    fun shouldReleaseHorizontalToParent(
        scale: Float,
        translateX: Float,
        panDeltaX: Float,
        viewWidth: Float,
        imageWidth: Float,
    ): Boolean {
        if (scale <= MIN_SCALE + ZOOM_ACTIVE_EPSILON) return true
        val maxX = maxTranslation(viewWidth, 0f, imageWidth, 1f, scale).first
        if (panDeltaX > 0f) return atLeftEdge(translateX, maxX)
        if (panDeltaX < 0f) return atRightEdge(translateX, maxX)
        return false
    }

    fun shouldBlockParentIntercept(scale: Float, pointerCount: Int): Boolean =
        pointerCount >= 2 || scale > MIN_SCALE + ZOOM_ACTIVE_EPSILON
}