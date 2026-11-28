package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class ImageLayoutMathTest {
    private val container = 800f

    @Test
    fun rightHandleRespectsMinMaxAndAnchorsLeftEdge() {
        val start = ImageLayoutMath.applyRightHandleDrag(container, 0.5f, 0.2f, 120f)
        assertTrue(start.widthFraction > 0.5f)
        assertTrue(start.widthFraction <= 1f)
        val min = ImageLayoutMath.applyRightHandleDrag(container, 0.26f, 0f, -400f)
        assertEquals(0.25f, min.widthFraction, 0.001f)
        val max = ImageLayoutMath.applyRightHandleDrag(container, 0.99f, 0.5f, 200f)
        assertEquals(1f, max.widthFraction, 0.001f)
        assertEquals(0.5f, max.horizontalBias, 0.001f)
    }

    @Test
    fun rightHandlePushesLeftWhenHittingRightWall() {
        val bias = 0.8f
        val before = ImageLayoutMath.leftPx(container, 0.6f, bias)
        val after = ImageLayoutMath.applyRightHandleDrag(container, 0.6f, bias, 300f)
        val leftAfter = ImageLayoutMath.leftPx(container, after.widthFraction, after.horizontalBias)
        assertTrue(leftAfter <= before + 1f)
        assertTrue(after.widthFraction <= 1f)
    }

    @Test
    fun horizontalDragAndSnap() {
        val dragged = ImageLayoutMath.applyHorizontalDrag(container, 0.5f, 0.1f, 200f)
        assertTrue(dragged > 0.1f)
        assertEquals(0f, ImageLayoutMath.snapBias(0.02f))
        assertEquals(0.5f, ImageLayoutMath.snapBias(0.49f))
        assertEquals(1f, ImageLayoutMath.snapBias(0.99f))
        assertNull(ImageLayoutMath.snapBias(0.25f))
    }

    @Test
    fun fullWidthBiasDoesNotDivideByZero() {
        val bias = ImageLayoutMath.applyHorizontalDrag(container, 1f, 0.3f, 100f)
        assertEquals(0.5f, bias, 0.001f)
        assertEquals(0.5f, ImageLayoutMath.biasFromLeftPx(container, 1f, 0f), 0.001f)
    }

    @Test
    fun legacyAlignmentMapsToBias() {
        assertEquals(0f, ImageLayoutMath.alignmentToBias(AttachmentAlignment.LEFT), 0.001f)
        assertEquals(0.5f, ImageLayoutMath.alignmentToBias(AttachmentAlignment.CENTER), 0.001f)
        assertEquals(1f, ImageLayoutMath.alignmentToBias(AttachmentAlignment.RIGHT), 0.001f)
        assertEquals(AttachmentAlignment.CENTER, ImageLayoutMath.biasToAlignment(0.52f))
    }

    @Test
    fun serializationRoundTripLegacyPresets() {
        listOf(50 to AttachmentAlignment.LEFT, 75 to AttachmentAlignment.CENTER, 100 to AttachmentAlignment.LEFT).forEach { (percent, align) ->
            val fraction = ImageLayoutMath.widthPercentToFraction(percent)
            val bias = ImageLayoutMath.alignmentToBias(align)
            val serialized = ImageLayoutMath.serializeLayout(fraction, bias)
            assertEquals(percent, serialized.widthPercent)
            assertEquals(align, serialized.alignment)
            if (percent < 100 && align != AttachmentAlignment.LEFT) {
                assertNull(serialized.horizontalBias)
            }
        }
    }

    @Test
    fun biasMarkdownRoundTrip() {
        val md = "![图 {bugu-width=68%} {bugu-bias=0.35}](attachment:id)"
        val ref = NoteAttachmentMarkdown.references(md).single()
        assertEquals(68, ref.widthPercent)
        assertEquals(0.35f, ref.resolvedHorizontalBias(), 0.01f)
        assertTrue(ref.markdown("attachment:id").contains("bugu-width=68%"))
    }

    @Test
    fun widthFractionFromStartPxDoesNotShiftBias() {
        val start = ImageLayoutMath.imageWidthPx(container, 1f)
        val fraction = ImageLayoutMath.widthFractionFromStartPx(container, start, -start * 0.3f)
        assertTrue(fraction < 1f)
        assertTrue(fraction >= ImageLayoutMath.MIN_WIDTH_FRACTION)
    }

    @Test
    fun widthFromStartPxShrinksFromFullWidth() {
        val start = ImageLayoutMath.imageWidthPx(container, 1f)
        val shrunk = ImageLayoutMath.widthFromStartPx(container, start, -start * 0.4f, 0.5f)
        assertTrue(shrunk.widthFraction < 1f)
        assertTrue(shrunk.widthFraction >= ImageLayoutMath.MIN_WIDTH_FRACTION)
        val minDrag = ImageLayoutMath.widthFromStartPx(container, start, -start * 2f, 0.5f)
        assertEquals(ImageLayoutMath.MIN_WIDTH_FRACTION, minDrag.widthFraction, 0.001f)
    }

    @Test
    fun alignedHandleDragLeftCenterRightFollowsFingerOneToOne() {
        val startWidth = 400f
        val pull = 40f
        val left = ImageLayoutMath.widthFractionFromAlignedHandleDrag(container, startWidth, AttachmentAlignment.LEFT, pull)
        assertEquals(440f / container, left, 0.001f)
        val center = ImageLayoutMath.widthFractionFromAlignedHandleDrag(container, startWidth, AttachmentAlignment.CENTER, pull)
        assertEquals(480f / container, center, 0.001f)
        val right = ImageLayoutMath.widthFractionFromAlignedHandleDrag(container, startWidth, AttachmentAlignment.RIGHT, pull)
        assertEquals(360f / container, right, 0.001f)
        val clamped = ImageLayoutMath.widthFractionFromAlignedHandleDrag(container, startWidth, AttachmentAlignment.LEFT, -startWidth * 4)
        assertEquals(ImageLayoutMath.MIN_WIDTH_FRACTION, clamped, 0.001f)
    }

    @Test
    fun layoutInvariantLeftPxFormula() {
        val fraction = 0.68f
        val bias = 0.35f
        val w = ImageLayoutMath.imageWidthPx(container, fraction)
        val left = ImageLayoutMath.leftPx(container, fraction, bias)
        val slack = container - w
        assertEquals(left, slack * bias, 0.5f)
        assertEquals(bias, ImageLayoutMath.biasFromLeftPx(container, fraction, left), 0.001f)
    }
}