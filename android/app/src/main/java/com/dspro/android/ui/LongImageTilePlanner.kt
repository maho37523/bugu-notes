package com.dspro.android.ui

import android.media.ExifInterface
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

internal data class ImageLogicalSize(val width: Int, val height: Int)

internal data class LongImageProbe(
    val valid: Boolean,
    val logical: ImageLogicalSize,
    val rawWidth: Int,
    val rawHeight: Int,
    val isLongImage: Boolean,
)

internal data class ImageRegion(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

internal data class ThumbnailCropPlan(
    val region: ImageRegion,
    val inSampleSize: Int,
    val decodedWidth: Int,
    val decodedHeight: Int,
)

internal data class FullscreenTilePlan(
    val sourceTop: Int,
    val sourceHeight: Int,
    val inSampleSize: Int,
    val displayWidth: Int,
    val displayHeight: Int,
)

internal object LongImageTilePlanner {
    const val LONG_SIDE_THRESHOLD = 4096
    const val LONG_ASPECT_THRESHOLD = 2.5f
    const val TILED_FULLSCREEN_ASPECT_THRESHOLD = 2.2f
    const val THUMB_MAX_SIDE = 1600
    const val TILE_DISPLAY_MAX_HEIGHT = 1600
    const val NORMAL_MAX_SIDE = 2048

    fun logicalSize(rawWidth: Int, rawHeight: Int, orientation: Int): ImageLogicalSize {
        if (rawWidth <= 0 || rawHeight <= 0) return ImageLogicalSize(0, 0)
        val swapped = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE
        return if (swapped) ImageLogicalSize(rawHeight, rawWidth) else ImageLogicalSize(rawWidth, rawHeight)
    }

    fun probe(rawWidth: Int, rawHeight: Int, orientation: Int = ExifInterface.ORIENTATION_NORMAL): LongImageProbe {
        val logical = logicalSize(rawWidth, rawHeight, orientation)
        if (logical.width <= 0 || logical.height <= 0) {
            return LongImageProbe(valid = false, logical, rawWidth, rawHeight, isLongImage = false)
        }
        return LongImageProbe(
            valid = true,
            logical = logical,
            rawWidth = rawWidth,
            rawHeight = rawHeight,
            isLongImage = isLongImage(logical.width, logical.height),
        )
    }

    fun probeFile(path: String): LongImageProbe {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(path, bounds)
        val orientation = runCatching {
            ExifInterface(path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        return probe(bounds.outWidth, bounds.outHeight, orientation)
    }

    fun isLongImage(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val ratio = height.toFloat() / width.toFloat()
        return width > LONG_SIDE_THRESHOLD || height > LONG_SIDE_THRESHOLD || ratio >= LONG_ASPECT_THRESHOLD
    }

    fun prefersTiledFullscreenPreview(probe: LongImageProbe): Boolean {
        if (!probe.valid) return false
        if (probe.isLongImage) return true
        val width = probe.logical.width
        val height = probe.logical.height
        if (width <= 0 || height <= 0) return false
        return height.toFloat() / width >= TILED_FULLSCREEN_ASPECT_THRESHOLD
    }

    fun thumbnailCropPlan(probe: LongImageProbe, maxSide: Int = THUMB_MAX_SIDE): ThumbnailCropPlan? {
        if (!probe.valid || probe.rawWidth <= 0 || probe.rawHeight <= 0) return null
        val cropHeight = min(probe.rawHeight, (probe.rawWidth * 1.4f).toInt().coerceAtLeast(1))
        val region = ImageRegion(0, 0, probe.rawWidth, cropHeight)
        val inSampleSize = sampleSizeForMaxSide(region.width, region.height, maxSide)
        val decodedWidth = (region.width / inSampleSize).coerceAtLeast(1)
        val decodedHeight = (region.height / inSampleSize).coerceAtLeast(1)
        return ThumbnailCropPlan(region, inSampleSize, decodedWidth, decodedHeight)
    }

    fun fullscreenTiles(probe: LongImageProbe, targetDisplayWidth: Int): List<FullscreenTilePlan> {
        if (!probe.valid || !prefersTiledFullscreenPreview(probe) || targetDisplayWidth <= 0) return emptyList()
        val rawWidth = probe.rawWidth
        val rawHeight = probe.rawHeight
        val inSampleSize = sampleSizeForMaxSide(rawWidth, rawHeight, targetDisplayWidth).coerceAtLeast(1)
        val displayWidth = (rawWidth / inSampleSize).coerceAtLeast(1)
        val sourceTileHeight = (TILE_DISPLAY_MAX_HEIGHT * inSampleSize).coerceAtLeast(1)
        val tiles = mutableListOf<FullscreenTilePlan>()
        var top = 0
        while (top < rawHeight) {
            val sourceHeight = min(sourceTileHeight, rawHeight - top)
            val displayHeight = (sourceHeight / inSampleSize).coerceAtLeast(1)
            tiles += FullscreenTilePlan(top, sourceHeight, inSampleSize, displayWidth, displayHeight)
            top += sourceHeight
        }
        return tiles
    }

    fun sampleSizeForMaxSide(width: Int, height: Int, maxSide: Int): Int {
        if (width <= 0 || height <= 0 || maxSide <= 0) return 1
        var sample = 1
        while (max(width, height) / sample > maxSide) sample *= 2
        return sample
    }

    fun normalDecodeSampleSize(probe: LongImageProbe): Int {
        if (!probe.valid) return 1
        return sampleSizeForMaxSide(probe.rawWidth, probe.rawHeight, NORMAL_MAX_SIDE)
    }
}