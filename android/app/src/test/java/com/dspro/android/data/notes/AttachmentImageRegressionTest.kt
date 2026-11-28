package com.dspro.android.data.notes

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AttachmentImageRegressionTest {
    @Test
    fun aspectRatioFallsBackWhenProbeMissing() {
        assertEquals(4f / 3f, AttachmentImage.aspectRatio(null, null), 0.001f)
    }

    @Test
    fun aspectRatioPrefersKnownDimensions() {
        assertEquals(2f, AttachmentImage.aspectRatio(2000 to 1000, null), 0.001f)
    }

    @Test
    fun debugDetailIsNullWhenCodeIsNull() {
        assertNull(AttachmentImage.debugDetail(null))
    }

    @Test
    fun computeImageDrawGeometryPreservesAspectForVariedSizes() {
        val cases = listOf(
            Case(1080, 2400, false),
            Case(2400, 1080, false),
            Case(1080, 1080, false),
            Case(800, 2200, true),
            Case(1080, 15000, true),
        )
        val fractions = listOf(0.5f, 0.75f, 1.0f)
        val container = 1080f
        val padding = 40f
        val maxPreview = 640f
        for (case in cases) {
            for (fraction in fractions) {
                val effectiveMax = AttachmentImageLayout.scaledMaxPreviewHeightPx(maxPreview, fraction)
                val geometry = AttachmentImageLayout.computeImageDrawGeometry(
                    bitmapWidth = case.width,
                    bitmapHeight = case.height,
                    containerWidthPx = container,
                    horizontalPaddingPx = padding,
                    widthFraction = fraction,
                    maxPreviewHeightPx = maxPreview,
                    isLongImage = case.longImage,
                    cropLongOnBitmap = true,
                )
                assertTrue(
                    "aspect ${case.width}x${case.height} @ $fraction",
                    geometry.aspectDelta() < 0.01f,
                )
                assertTrue(geometry.dstWidth <= container)
                assertTrue(geometry.dstHeight <= effectiveMax + 0.5f)
                assertTrue(geometry.srcWidth > 0 && geometry.srcHeight > 0)
                assertTrue(geometry.srcLeft >= 0 && geometry.srcTop >= 0)
                assertTrue(geometry.srcLeft + geometry.srcWidth <= case.width)
                assertTrue(geometry.srcTop + geometry.srcHeight <= case.height)
            }
        }
    }

    @Test
    fun decodedThumbnailUsesBitmapPixelsWithoutDoubleCrop() {
        val thumb = 571 to 800
        val thumbGeom = AttachmentImageLayout.computeImageDrawGeometry(
            bitmapWidth = thumb.first,
            bitmapHeight = thumb.second,
            containerWidthPx = 1080f,
            horizontalPaddingPx = 40f,
            widthFraction = 1f,
            maxPreviewHeightPx = 480f,
            isLongImage = true,
            cropLongOnBitmap = false,
        )
        assertTrue(thumbGeom.aspectDelta() < 0.01f)
        assertTrue(thumbGeom.dstHeight <= 480.5f)
        val logicalDistorted = AttachmentImageLayout.computeImageDrawGeometry(
            bitmapWidth = thumb.first,
            bitmapHeight = thumb.second,
            containerWidthPx = 1080f,
            horizontalPaddingPx = 40f,
            widthFraction = 1f,
            maxPreviewHeightPx = 480f,
            isLongImage = true,
            cropLongOnBitmap = true,
        )
        assertTrue(logicalDistorted.dstWidth > thumbGeom.dstWidth)
    }

    @Test
    fun widthPresetsProduceStrictlyIncreasingDestinationWidthsForPortraitScreenshot() {
        val container = 1080f
        val padding = 40f
        val baseMax = 640f
        data class TierCase(val width: Int, val height: Int, val longImage: Boolean)
        val cases = listOf(
            TierCase(1080, 2400, longImage = false),
            TierCase(900, 15000, longImage = true),
        )
        for (case in cases) {
            val widths = listOf(0.5f, 0.75f, 1.0f).map { fraction ->
                AttachmentImageLayout.computeImageDrawGeometry(
                    bitmapWidth = case.width,
                    bitmapHeight = case.height,
                    containerWidthPx = container,
                    horizontalPaddingPx = padding,
                    widthFraction = fraction,
                    maxPreviewHeightPx = baseMax,
                    isLongImage = case.longImage,
                    cropLongOnBitmap = true,
                ).dstWidth
            }
            assertTrue("w50 < w75 for ${case.width}x${case.height}", widths[0] < widths[1])
            assertTrue("w75 < w100 for ${case.width}x${case.height}", widths[1] < widths[2])
            if (!case.longImage) {
                for (fraction in listOf(0.5f, 0.75f, 1.0f)) {
                    val geometry = AttachmentImageLayout.computeImageDrawGeometry(
                        bitmapWidth = case.width,
                        bitmapHeight = case.height,
                        containerWidthPx = container,
                        horizontalPaddingPx = padding,
                        widthFraction = fraction,
                        maxPreviewHeightPx = baseMax,
                        isLongImage = false,
                        cropLongOnBitmap = true,
                    )
                    val srcAspect = case.width.toFloat() / case.height
                    val dstAspect = geometry.dstWidth / geometry.dstHeight
                    assertTrue(abs(srcAspect - dstAspect) < 0.01f)
                }
            }
        }
    }

  private data class Case(val width: Int, val height: Int, val longImage: Boolean)
}