package com.dspro.android.data.notes

import kotlin.math.abs

/**
 * Pinch / pan / double-tap zoom math for the unified image gallery (no Android deps).
 */
internal object GalleryZoomMath {
    const val MIN_SCALE = 1f
    const val MAX_SCALE = 4f
    const val DOUBLE_TAP_SCALE = 2.5f
    const val SCALE_IDLE_EPSILON = 0.01f
    const val SCALE_ACTIVE_THRESHOLD = 1.01f

    fun clampScale(scale: Float): Float = scale.coerceIn(MIN_SCALE, MAX_SCALE)

    fun maxOffset(viewportSize: Float, baseContentSize: Float, scale: Float): Float {
        val scaled = baseContentSize * scale
        return ((scaled - viewportSize) / 2f).coerceAtLeast(0f)
    }

    fun clampOffset(offset: Float, max: Float): Float = offset.coerceIn(-max, max)

    fun clampPan(offsetX: Float, offsetY: Float, viewportW: Float, viewportH: Float, baseW: Float, baseH: Float, scale: Float): Pair<Float, Float> {
        val maxX = maxOffset(viewportW, baseW, scale)
        val maxY = maxOffset(viewportH, baseH, scale)
        return clampOffset(offsetX, maxX) to clampOffset(offsetY, maxY)
    }

    /**
     * Keep [focalX], [focalY] (viewport coordinates) anchored while scale changes from [oldScale] to [newScale].
     * [baseW]/[baseH] are unscaled fitted content size in the viewport; offsets apply via graphicsLayer translation.
     */
    fun zoomAroundFocal(
        oldScale: Float,
        newScale: Float,
        offsetX: Float,
        offsetY: Float,
        focalX: Float,
        focalY: Float,
        viewportCenterX: Float,
        viewportCenterY: Float,
    ): Pair<Float, Float> {
        if (abs(newScale - oldScale) < 1e-5f) return offsetX to offsetY
        val ratio = newScale / oldScale.coerceAtLeast(MIN_SCALE)
        val dx = focalX - viewportCenterX
        val dy = focalY - viewportCenterY
        val newOffsetX = (offsetX + dx) * ratio - dx
        val newOffsetY = (offsetY + dy) * ratio - dy
        return newOffsetX to newOffsetY
    }

    fun toggleDoubleTapScale(current: Float): Float =
        if (current > SCALE_ACTIVE_THRESHOLD) MIN_SCALE else DOUBLE_TAP_SCALE

    enum class PointerArbitration {
        NONE,
        SINGLE_FINGER_PAN,
        MULTI_FINGER_TRANSFORM,
    }

    fun arbitratePointer(pointerCount: Int, scale: Float): PointerArbitration = when {
        pointerCount >= 2 -> PointerArbitration.MULTI_FINGER_TRANSFORM
        pointerCount == 1 && scale > SCALE_ACTIVE_THRESHOLD -> PointerArbitration.SINGLE_FINGER_PAN
        else -> PointerArbitration.NONE
    }

    fun shouldConsumeSingleFinger(scale: Float): Boolean = scale > SCALE_ACTIVE_THRESHOLD

    fun shouldConsumeMultiFinger(): Boolean = true

    data class ZoomState(val scale: Float, val offsetX: Float, val offsetY: Float)

    fun initialZoomState(): ZoomState = ZoomState(MIN_SCALE, 0f, 0f)

    fun resetOnPageChange(): ZoomState = initialZoomState()

    fun offsetsAtUnitScale(): Pair<Float, Float> = 0f to 0f
}