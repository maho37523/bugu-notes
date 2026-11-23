package com.dspro.android.ui

import android.media.ExifInterface
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LongImageTilePlannerTest {
    @Test
    fun detectsLongScreenshotAndPlansSafeThumbnailAndTiles() {
        val probe = LongImageTilePlanner.probe(1080, 15000, ExifInterface.ORIENTATION_NORMAL)
        assertTrue(probe.valid)
        assertTrue(probe.isLongImage)
        val thumb = requireNotNull(LongImageTilePlanner.thumbnailCropPlan(probe))
        assertTrue(thumb.decodedWidth <= LongImageTilePlanner.THUMB_MAX_SIDE)
        assertTrue(thumb.decodedHeight <= LongImageTilePlanner.THUMB_MAX_SIDE)
        val tiles = LongImageTilePlanner.fullscreenTiles(probe, 1080)
        assertTrue(tiles.isNotEmpty())
        assertEquals(0, tiles.first().sourceTop)
        assertEquals(15000, tiles.last().sourceTop + tiles.last().sourceHeight)
        tiles.forEach { tile ->
            assertTrue(tile.displayHeight <= LongImageTilePlanner.TILE_DISPLAY_MAX_HEIGHT)
            assertTrue(tile.displayWidth <= 1080)
        }
    }

    @Test
    fun regularImageIsNotLong() {
        val probe = LongImageTilePlanner.probe(1080, 1920, ExifInterface.ORIENTATION_NORMAL)
        assertTrue(probe.valid)
        assertFalse(probe.isLongImage)
        assertTrue(LongImageTilePlanner.fullscreenTiles(probe, 1080).isEmpty())
    }

    @Test
    fun invalidDimensionsAreSafe() {
        val zero = LongImageTilePlanner.probe(0, 0, ExifInterface.ORIENTATION_NORMAL)
        assertFalse(zero.valid)
        assertFalse(zero.isLongImage)
        val negative = LongImageTilePlanner.probe(-10, 100, ExifInterface.ORIENTATION_NORMAL)
        assertFalse(negative.valid)
        assertFalse(negative.isLongImage)
    }
}