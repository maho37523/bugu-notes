package com.dspro.android.ui.components

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.ImageView
import android.widget.OverScroller
import com.dspro.android.data.notes.ImageZoomMatrixMath
import kotlin.math.abs

/**
 * Native pinch-zoom image view with matrix scaling and parent touch arbitration.
 */
internal class ZoomableImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
) : ImageView(context, attrs) {

    var onScaleChanged: ((Float) -> Unit)? = null
    var onSingleTap: (() -> Unit)? = null

    private val drawMatrix = Matrix()
    private var baseFitScale = 1f
    private var zoomMultiplier = 1f
    private var translateX = 0f
    private var translateY = 0f
    private var imageWidth = 0f
    private var imageHeight = 0f
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var boundImageKey: String? = null
    private val flingScroller = OverScroller(context)

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val viewW = width.toFloat()
                val viewH = height.toFloat()
                if (viewW <= 0f || viewH <= 0f) return false
                val oldAbs = absoluteMatrixScale()
                val targetMul = ImageZoomMatrixMath.clampScale(zoomMultiplier * detector.scaleFactor)
                val newAbs = baseFitScale * targetMul
                val (newX, newY) = ImageZoomMatrixMath.scaleAboutFocal(
                    oldScale = oldAbs,
                    newScale = newAbs,
                    translateX = translateX,
                    translateY = translateY,
                    focalX = detector.focusX,
                    focalY = detector.focusY,
                    viewCenterX = viewW / 2f,
                    viewCenterY = viewH / 2f,
                )
                zoomMultiplier = targetMul
                translateX = newX
                translateY = newY
                applyMatrix()
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
        },
    )

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                onSingleTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                val targetMul = ImageZoomMatrixMath.toggleDoubleTapScale(zoomMultiplier)
                animateToMultiplier(targetMul, e.x, e.y)
                return true
            }

            override fun onDown(e: MotionEvent): Boolean {
                flingScroller.forceFinished(true)
                return true
            }

            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float,
            ): Boolean {
                if (zoomMultiplier <= ImageZoomMatrixMath.MIN_SCALE + ImageZoomMatrixMath.ZOOM_ACTIVE_EPSILON) return false
                flingScroller.fling(
                    translateX.toInt(),
                    translateY.toInt(),
                    velocityX.toInt(),
                    velocityY.toInt(),
                    Int.MIN_VALUE,
                    Int.MAX_VALUE,
                    Int.MIN_VALUE,
                    Int.MAX_VALUE,
                )
                postOnAnimation(flingRunnable)
                return true
            }
        },
    )

    private val flingRunnable = object : Runnable {
        override fun run() {
            if (!flingScroller.computeScrollOffset()) return
            translateX = flingScroller.currX.toFloat()
            translateY = flingScroller.currY.toFloat()
            clampTranslation(width.toFloat(), height.toFloat())
            applyMatrix()
            postOnAnimation(this)
        }
    }

    init {
        scaleType = ScaleType.MATRIX
        isClickable = true
    }

    /** Bind bitmap once per [imageKey]; skips matrix reset when key unchanged. */
    fun bindImage(imageKey: String, bitmap: Bitmap) {
        if (imageKey == boundImageKey && drawable != null) return
        boundImageKey = imageKey
        imageWidth = bitmap.width.toFloat().coerceAtLeast(1f)
        imageHeight = bitmap.height.toFloat().coerceAtLeast(1f)
        super.setImageBitmap(bitmap)
        resetZoom()
    }

    fun resetZoom() {
        zoomMultiplier = ImageZoomMatrixMath.MIN_SCALE
        val viewW = width.toFloat()
        val viewH = height.toFloat()
        if (imageWidth > 0f && imageHeight > 0f && viewW > 0f && viewH > 0f) {
            val fit = ImageZoomMatrixMath.fitCenterState(viewW, viewH, imageWidth, imageHeight)
            baseFitScale = fit.scale
            translateX = fit.translateX
            translateY = fit.translateY
        } else {
            baseFitScale = 1f
            translateX = 0f
            translateY = 0f
        }
        applyMatrix()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (boundImageKey != null) resetZoom()
    }

    fun currentScale(): Float = zoomMultiplier.coerceIn(
        ImageZoomMatrixMath.MIN_SCALE,
        ImageZoomMatrixMath.MAX_SCALE,
    )

    fun absoluteMatrixScale(): Float = baseFitScale * zoomMultiplier

    fun shouldSkipBitmapResetForSameKey(imageKey: String): Boolean =
        imageKey == boundImageKey && drawable != null

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastPanX = event.x
                lastPanY = event.y
                val zoomed = zoomMultiplier > ImageZoomMatrixMath.MIN_SCALE + ImageZoomMatrixMath.ZOOM_ACTIVE_EPSILON
                parent?.requestDisallowInterceptTouchEvent(zoomed)
            }
            MotionEvent.ACTION_POINTER_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
        }
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1) {
                    val dx = event.x - lastPanX
                    val dy = event.y - lastPanY
                    if (zoomMultiplier > ImageZoomMatrixMath.MIN_SCALE + ImageZoomMatrixMath.ZOOM_ACTIVE_EPSILON) {
                        translateX += dx
                        translateY += dy
                        clampTranslation(width.toFloat(), height.toFloat())
                        applyMatrix()
                        val release = ImageZoomMatrixMath.shouldReleaseHorizontalToParent(
                            zoomMultiplier,
                            translateX,
                            dx,
                            width.toFloat(),
                            imageWidth * baseFitScale,
                        )
                        parent?.requestDisallowInterceptTouchEvent(!release)
                    } else {
                        parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                lastPanX = event.x
                lastPanY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun clampTranslation(viewW: Float, viewH: Float) {
        val clamped = ImageZoomMatrixMath.clampTranslation(
            translateX,
            translateY,
            viewW,
            viewH,
            imageWidth,
            imageHeight,
            scale = absoluteMatrixScale(),
        )
        translateX = clamped.first
        translateY = clamped.second
    }

    private fun applyMatrix() {
        val viewW = width.toFloat()
        val viewH = height.toFloat()
        clampTranslation(viewW, viewH)
        val scale = absoluteMatrixScale()
        drawMatrix.setScale(scale, scale)
        drawMatrix.postTranslate(translateX, translateY)
        imageMatrix = drawMatrix
        onScaleChanged?.invoke(zoomMultiplier)
    }

    private fun animateToMultiplier(targetMul: Float, focalX: Float, focalY: Float) {
        val viewW = width.toFloat()
        val viewH = height.toFloat()
        val startMul = zoomMultiplier
        val endMul = ImageZoomMatrixMath.clampScale(targetMul)
        val startScale = absoluteMatrixScale()
        val endScale = baseFitScale * endMul
        val startX = translateX
        val startY = translateY
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            addUpdateListener { animator ->
                val t = animator.animatedValue as Float
                zoomMultiplier = startMul + (endMul - startMul) * t
                val scale = startScale + (endScale - startScale) * t
                val (newX, newY) = ImageZoomMatrixMath.scaleAboutFocal(
                    startScale,
                    scale,
                    startX,
                    startY,
                    focalX,
                    focalY,
                    viewW / 2f,
                    viewH / 2f,
                )
                translateX = newX
                translateY = newY
                if (t >= 1f && abs(endMul - ImageZoomMatrixMath.MIN_SCALE) < ImageZoomMatrixMath.ZOOM_ACTIVE_EPSILON) {
                    resetZoom()
                } else {
                    applyMatrix()
                }
            }
            start()
        }
    }

    override fun setImageDrawable(drawable: Drawable?) {
        if (drawable == null) {
            boundImageKey = null
            super.setImageDrawable(null)
        } else {
            super.setImageDrawable(drawable)
        }
    }
}