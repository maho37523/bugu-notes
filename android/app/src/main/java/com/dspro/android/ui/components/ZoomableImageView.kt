package com.dspro.android.ui.components

import android.animation.ValueAnimator
import android.content.Context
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
    /** Fit-center baseline scale (image units → view units). */
    private var baseFitScale = 1f
    /** User zoom multiplier on top of fit (1f..5f). */
    private var zoomMultiplier = 1f
    private var translateX = 0f
    private var translateY = 0f
    private var imageWidth = 0f
    private var imageHeight = 0f
    private var lastPanX = 0f
    private var lastPanY = 0f
    private var panning = false
    private val flingScroller = OverScroller(context)

    private val scaleDetector = ScaleGestureDetector(
        context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val viewW = width.toFloat()
                val viewH = height.toFloat()
                if (viewW <= 0f || viewH <= 0f) return false
                val old = currentScale()
                val targetMultiplier = ImageZoomMatrixMath.clampScale(zoomMultiplier * detector.scaleFactor)
                val proposedScale = baseFitScale * targetMultiplier
                val (newX, newY) = ImageZoomMatrixMath.scaleAboutFocal(
                    oldScale = old,
                    newScale = proposedScale,
                    translateX = translateX,
                    translateY = translateY,
                    focalX = detector.focusX,
                    focalY = detector.focusY,
                    viewCenterX = viewW / 2f,
                    viewCenterY = viewH / 2f,
                )
                zoomMultiplier = targetMultiplier
                translateX = newX
                translateY = newY
                applyMatrix()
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
            val viewW = width.toFloat()
            val viewH = height.toFloat()
            translateX = flingScroller.currX.toFloat()
            translateY = flingScroller.currY.toFloat()
            clampTranslation(viewW, height.toFloat())
            applyMatrix()
            postOnAnimation(this)
        }
    }

    init {
        scaleType = ScaleType.MATRIX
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

    override fun setImageDrawable(drawable: Drawable?) {
        super.setImageDrawable(drawable)
        imageWidth = drawable?.intrinsicWidth?.toFloat()?.coerceAtLeast(0f) ?: 0f
        imageHeight = drawable?.intrinsicHeight?.toFloat()?.coerceAtLeast(0f) ?: 0f
        resetZoom()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetZoom()
    }

    /** Display scale relative to fit-center = 1×. */
    fun currentScale(): Float = zoomMultiplier.coerceIn(
        ImageZoomMatrixMath.MIN_SCALE,
        ImageZoomMatrixMath.MAX_SCALE,
    )

    fun absoluteMatrixScale(): Float = baseFitScale * zoomMultiplier

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        val scale = absoluteMatrixScale()
        val multi = event.pointerCount >= 2
        if (ImageZoomMatrixMath.shouldBlockParentIntercept(zoomMultiplier, event.pointerCount)) {
            var release = false
            if (!multi && panning && event.pointerCount == 1) {
                val dx = event.x - lastPanX
                release = ImageZoomMatrixMath.shouldReleaseHorizontalToParent(
                    zoomMultiplier,
                    translateX,
                    dx,
                    width.toFloat(),
                    imageWidth * baseFitScale,
                )
            }
            parent?.requestDisallowInterceptTouchEvent(!release)
        } else {
            parent?.requestDisallowInterceptTouchEvent(false)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastPanX = event.x
                lastPanY = event.y
                panning = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!scaleDetector.isInProgress && event.pointerCount == 1 &&
                    zoomMultiplier > ImageZoomMatrixMath.MIN_SCALE + ImageZoomMatrixMath.ZOOM_ACTIVE_EPSILON
                ) {
                    val dx = event.x - lastPanX
                    val dy = event.y - lastPanY
                    translateX += dx
                    translateY += dy
                    lastPanX = event.x
                    lastPanY = event.y
                    clampTranslation(width.toFloat(), height.toFloat())
                    applyMatrix()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                panning = false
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
        val startScale = baseFitScale * startMul
        val endScale = baseFitScale * endMul
        val startX = translateX
        val startY = translateY
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220
            addUpdateListener { animator ->
                val t = animator.animatedValue as Float
                val mul = startMul + (endMul - startMul) * t
                zoomMultiplier = mul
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
}