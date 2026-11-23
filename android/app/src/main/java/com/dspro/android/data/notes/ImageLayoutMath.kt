package com.dspro.android.data.notes

/**
 * Pure layout math for inline note images (no Android dependencies).
 */
internal object ImageLayoutMath {
    const val MIN_WIDTH_FRACTION = 0.25f
    const val MAX_WIDTH_FRACTION = 1.0f
    const val SNAP_THRESHOLD = 0.03f
    private const val FULL_WIDTH_EPSILON = 0.01f

    fun widthPercentToFraction(percent: Int): Float =
        (percent.coerceIn(20, 100) / 100f).coerceIn(MIN_WIDTH_FRACTION, MAX_WIDTH_FRACTION)

    fun fractionToWidthPercent(fraction: Float): Int =
        (fraction.coerceIn(MIN_WIDTH_FRACTION, MAX_WIDTH_FRACTION) * 100f).toInt().coerceIn(25, 100)

    fun alignmentToBias(alignment: AttachmentAlignment): Float = when (alignment) {
        AttachmentAlignment.LEFT -> 0f
        AttachmentAlignment.CENTER -> 0.5f
        AttachmentAlignment.RIGHT -> 1f
    }

    fun biasToAlignment(bias: Float): AttachmentAlignment = when {
        bias <= SNAP_THRESHOLD -> AttachmentAlignment.LEFT
        bias >= 1f - SNAP_THRESHOLD -> AttachmentAlignment.RIGHT
        kotlin.math.abs(bias - 0.5f) <= SNAP_THRESHOLD -> AttachmentAlignment.CENTER
        bias < 0.5f -> AttachmentAlignment.LEFT
        else -> AttachmentAlignment.RIGHT
    }

    fun resolvedBias(widthFraction: Float, alignment: AttachmentAlignment, explicitBias: Float?): Float {
        if (widthFraction >= 1f - FULL_WIDTH_EPSILON) return 0.5f
        explicitBias?.let { return it.coerceIn(0f, 1f) }
        return alignmentToBias(alignment)
    }

    fun imageWidthPx(containerWidth: Float, widthFraction: Float): Float =
        containerWidth * widthFraction.coerceIn(MIN_WIDTH_FRACTION, MAX_WIDTH_FRACTION)

    fun leftPx(containerWidth: Float, widthFraction: Float, bias: Float): Float {
        val width = imageWidthPx(containerWidth, widthFraction)
        val slack = (containerWidth - width).coerceAtLeast(0f)
        if (slack <= 0.5f) return 0f
        return slack * bias.coerceIn(0f, 1f)
    }

    fun biasFromLeftPx(containerWidth: Float, widthFraction: Float, leftPx: Float): Float {
        val width = imageWidthPx(containerWidth, widthFraction)
        val slack = containerWidth - width
        if (slack <= 0.5f) return 0.5f
        return (leftPx / slack).coerceIn(0f, 1f)
    }

    data class ResizeResult(val widthFraction: Float, val horizontalBias: Float)

    /**
     * Resize from a stable gesture start width plus cumulative window-horizontal delta (avoids local jitter).
     */
    /** Width resize only — does not move alignment / bias. */
    /** Maps window-horizontal pull on the resize handle to width delta for each block alignment. */
    fun handleDragDeltaWidth(alignment: AttachmentAlignment, rawDeltaX: Float): Float = when (alignment) {
        AttachmentAlignment.LEFT -> rawDeltaX
        AttachmentAlignment.CENTER -> rawDeltaX * 2f
        AttachmentAlignment.RIGHT -> -rawDeltaX
    }

    fun widthFractionFromAlignedHandleDrag(
        containerWidth: Float,
        startWidthPx: Float,
        alignment: AttachmentAlignment,
        rawDeltaX: Float,
    ): Float = widthFractionFromStartPx(
        containerWidth,
        startWidthPx,
        handleDragDeltaWidth(alignment, rawDeltaX),
    )

    fun widthFractionFromStartPx(
        containerWidth: Float,
        startWidthPx: Float,
        cumulativeDeltaX: Float,
    ): Float {
        val wNew = (startWidthPx + cumulativeDeltaX).coerceIn(
            MIN_WIDTH_FRACTION * containerWidth,
            containerWidth,
        )
        return (wNew / containerWidth).coerceIn(MIN_WIDTH_FRACTION, MAX_WIDTH_FRACTION)
    }

    fun widthFromStartPx(
        containerWidth: Float,
        startWidthPx: Float,
        cumulativeDeltaX: Float,
        startBias: Float,
    ): ResizeResult {
        val widthNew = widthFractionFromStartPx(containerWidth, startWidthPx, cumulativeDeltaX)
        return ResizeResult(widthNew, startBias)
    }

    fun applyRightHandleDrag(
        containerWidth: Float,
        widthFractionOld: Float,
        biasOld: Float,
        deltaX: Float,
    ): ResizeResult {
        val wOld = imageWidthPx(containerWidth, widthFractionOld)
        val leftPxOld = leftPx(containerWidth, widthFractionOld, biasOld)
        val wNew = (wOld + deltaX).coerceIn(
            MIN_WIDTH_FRACTION * containerWidth,
            containerWidth,
        )
        val widthNew = (wNew / containerWidth).coerceIn(MIN_WIDTH_FRACTION, MAX_WIDTH_FRACTION)
        val leftPxNew = leftPxOld.coerceAtMost(containerWidth - wNew).coerceAtLeast(0f)
        val slackNew = containerWidth - wNew
        val biasNew = if (slackNew <= 0.5f) {
            0.5f
        } else {
            (leftPxNew / slackNew).coerceIn(0f, 1f)
        }
        return ResizeResult(widthNew, biasNew)
    }

    fun applyHorizontalDrag(
        containerWidth: Float,
        widthFraction: Float,
        biasOld: Float,
        deltaX: Float,
    ): Float {
        if (widthFraction >= 1f - FULL_WIDTH_EPSILON) return 0.5f
        val width = imageWidthPx(containerWidth, widthFraction)
        val leftPxOld = leftPx(containerWidth, widthFraction, biasOld)
        val leftPxNew = (leftPxOld + deltaX).coerceIn(0f, containerWidth - width)
        return biasFromLeftPx(containerWidth, widthFraction, leftPxNew)
    }

    fun snapBias(bias: Float): Float? = when {
        bias <= SNAP_THRESHOLD -> 0f
        bias >= 1f - SNAP_THRESHOLD -> 1f
        kotlin.math.abs(bias - 0.5f) <= SNAP_THRESHOLD -> 0.5f
        else -> null
    }

    data class SerializedLayout(
        val widthPercent: Int,
        val alignment: AttachmentAlignment,
        val horizontalBias: Float?,
    )

    fun serializeLayout(widthFraction: Float, bias: Float): SerializedLayout {
        val percent = fractionToWidthPercent(widthFraction)
        val snapped = snapBias(bias)
        val alignment = biasToAlignment(snapped ?: bias)
        val explicitBias = if (widthFraction < 1f - FULL_WIDTH_EPSILON && snapped == null) {
            bias.coerceIn(0f, 1f)
        } else {
            null
        }
        return SerializedLayout(percent, alignment, explicitBias)
    }

    fun parseWidthPercent(raw: String?): Int =
        raw?.toIntOrNull()?.coerceIn(20, 100) ?: 100

    fun parseAlignmentToken(raw: String?): AttachmentAlignment =
        AttachmentAlignment.parse(raw)

    fun parseBiasToken(raw: String?): Float? =
        raw?.toFloatOrNull()?.coerceIn(0f, 1f)

    fun legacyPresetFraction(percent: Int): Float = widthPercentToFraction(percent)

    /** Editor block box from logical (EXIF-corrected) pixel size and container fraction. */
    fun blockBoxPx(
        containerWidthPx: Float,
        widthFraction: Float,
        logicalWidth: Int,
        logicalHeight: Int,
        maxPreviewHeightPx: Float,
        longImage: Boolean,
    ): Pair<Float, Float> {
        val measure = AttachmentImageLayout.layout(
            containerWidthPx = containerWidthPx,
            horizontalPaddingPx = 0f,
            widthPercent = fractionToWidthPercent(widthFraction),
            imageWidth = logicalWidth.coerceAtLeast(1),
            imageHeight = logicalHeight.coerceAtLeast(1),
            longImage = longImage,
            maxPreviewHeightPx = maxPreviewHeightPx,
        )
        return measure.width to measure.height
    }
}