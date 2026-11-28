package com.dspro.android.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.Build
import android.util.Log
import com.dspro.android.data.notes.AttachmentFileHealth
import com.dspro.android.data.notes.AttachmentImage
import com.dspro.android.data.notes.AttachmentImageIngest
import com.dspro.android.data.notes.probeAttachmentFile
import java.io.File
import java.io.FileInputStream

internal data class DecodedLocalImage(val bitmap: Bitmap, val isLongImage: Boolean)

internal enum class ImageDecodeFailure {
    MISSING,
    EMPTY,
    UNREADABLE,
    REGION_UNSUPPORTED,
}

internal data class ImageDecodeResult(
    val image: DecodedLocalImage? = null,
    val failure: ImageDecodeFailure? = null,
    val detail: String? = null,
)

internal object LocalImageDecode {
    fun decodeForThumbnail(path: String): DecodedLocalImage? = decode(path) { probe ->
        if (probe.isLongImage) {
            val plan = LongImageTilePlanner.thumbnailCropPlan(probe) ?: return@decode null
            decodeRegion(path, plan.region, plan.inSampleSize)?.let { DecodedLocalImage(it, true) }
        } else {
            val sample = LongImageTilePlanner.normalDecodeSampleSize(probe)
            decodeFull(path, sample)?.let { DecodedLocalImage(it, false) }
        }
    }

    fun decodeForPreview(path: String, maxSide: Int): DecodedLocalImage? = decode(path) { probe ->
        if (probe.isLongImage) {
            val plan = LongImageTilePlanner.thumbnailCropPlan(probe, maxSide.coerceAtMost(LongImageTilePlanner.THUMB_MAX_SIDE))
                ?: return@decode null
            decodeRegion(path, plan.region, plan.inSampleSize)?.let { DecodedLocalImage(it, true) }
        } else {
            val sample = LongImageTilePlanner.sampleSizeForMaxSide(probe.rawWidth, probe.rawHeight, maxSide)
            decodeFull(path, sample)?.let { DecodedLocalImage(it, false) }
        }
    }

    fun decodeWithReason(path: String, maxSide: Int): ImageDecodeResult {
        val file = File(path)
        val health = probeAttachmentFile(file)
        when (health) {
            AttachmentFileHealth.MISSING -> {
                AttachmentImage.logDecodeFailure(path, "FILE_MISSING")
                return ImageDecodeResult(failure = ImageDecodeFailure.MISSING)
            }
            AttachmentFileHealth.EMPTY -> {
                AttachmentImage.logDecodeFailure(path, "FILE_EMPTY")
                return ImageDecodeResult(failure = ImageDecodeFailure.EMPTY)
            }
            AttachmentFileHealth.UNREADABLE -> {
                AttachmentImage.logDecodeFailure(path, "PROBE_UNREADABLE")
                return ImageDecodeResult(failure = ImageDecodeFailure.UNREADABLE)
            }
            AttachmentFileHealth.OK -> Unit
        }
        val probe = LongImageTilePlanner.probeFile(path)
        if (!probe.valid) {
            AttachmentImage.logDecodeFailure(path, "PROBE_INVALID")
            return ImageDecodeResult(failure = ImageDecodeFailure.UNREADABLE, detail = "PROBE_INVALID")
        }
        if (probe.isLongImage && !AttachmentImageIngest.regionDecoderSupported(path)) {
            AttachmentImage.logDecodeFailure(path, "REGION_UNSUPPORTED")
            return ImageDecodeResult(failure = ImageDecodeFailure.REGION_UNSUPPORTED)
        }
        val image = decodeForPreview(path, maxSide)
        return if (image != null) {
            ImageDecodeResult(image)
        } else {
            AttachmentImage.logDecodeFailure(path, "DECODE_ERROR maxSide=$maxSide")
            ImageDecodeResult(failure = ImageDecodeFailure.UNREADABLE, detail = "DECODE_ERROR")
        }
    }

    fun decodeTile(path: String, plan: FullscreenTilePlan, rawWidth: Int): Bitmap? {
        val region = ImageRegion(0, plan.sourceTop, rawWidth, plan.sourceTop + plan.sourceHeight)
        return decodeRegion(path, region, plan.inSampleSize)
    }

    fun decodeForEditor(path: String, maxSide: Int = 1000): DecodedLocalImage? = decodeForPreview(path, maxSide)

    private inline fun decode(path: String, block: (LongImageProbe) -> DecodedLocalImage?): DecodedLocalImage? {
        val file = File(path)
        val health = probeAttachmentFile(file)
        if (health != AttachmentFileHealth.OK) {
            AttachmentImage.logDecodeFailure(path, "跳过解码 health=$health")
            return null
        }
        val probe = LongImageTilePlanner.probeFile(path)
        if (!probe.valid) {
            AttachmentImage.logDecodeFailure(path, "图片尺寸无效")
            return null
        }
        return block(probe)
    }

    private fun decodeFull(path: String, inSampleSize: Int): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val fromDecoder = runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(File(path))) { decoder, _, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                    decoder.setTargetSampleSize(inSampleSize.coerceAtLeast(1))
                }
            }.onFailure {
                AttachmentImage.logDecodeFailure(path, "ImageDecoder 回退 BitmapFactory", it)
            }.getOrNull()
            if (fromDecoder != null) return ensureSoftware(fromDecoder, path)
        }
        val options = BitmapFactory.Options().apply {
            this.inSampleSize = inSampleSize.coerceAtLeast(1)
        }
        return BitmapFactory.decodeFile(path, options)
    }

    private fun ensureSoftware(bitmap: Bitmap, path: String): Bitmap {
        if (bitmap.config != Bitmap.Config.HARDWARE) return bitmap
        return bitmap.copy(Bitmap.Config.ARGB_8888, false).also {
            bitmap.recycle()
            AttachmentImage.logDecodeFailure(path, "HARDWARE bitmap 已转软件位图")
        }
    }

    private fun decodeRegion(path: String, region: ImageRegion, inSampleSize: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize.coerceAtLeast(1) }
        return runCatching {
            FileInputStream(path).use { stream ->
                val decoder = BitmapRegionDecoder.newInstance(stream, false)
                    ?: throw IllegalStateException("BitmapRegionDecoder 不支持此格式")
                val rect = Rect(region.left, region.top, region.right, region.bottom)
                decoder.decodeRegion(rect, options).also { decoder.recycle() }
            }
        }.onFailure { AttachmentImage.logDecodeFailure(path, "区域解码失败", it) }.getOrNull()
    }
}