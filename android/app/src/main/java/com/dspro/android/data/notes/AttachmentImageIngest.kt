package com.dspro.android.data.notes

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.os.Build
import android.util.Log
import com.dspro.android.ui.LongImageTilePlanner
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

internal data class NormalizedImage(
    val file: File,
    val mime: String,
    val size: Long,
    val isLongImage: Boolean,
)

internal class AttachmentImageException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal object AttachmentImageIngest {
    private const val TAG = AttachmentImage.TAG
    const val THUMB_MAX_WIDTH = 1080
  const val NORMALIZED_JPEG_QUALITY = 92
    private val transcodeMime = setOf(
        "image/heic", "image/heif", "image/avif", "image/heic-sequence", "image/heif-sequence",
    )

    fun isImageMime(mime: String): Boolean = mime.startsWith("image/")

    fun needsTranscode(mime: String, path: String): Boolean {
        if (transcodeMime.contains(mime.lowercase())) return true
        if (!regionDecoderSupported(path)) return true
        return probeAttachmentFile(File(path)) != AttachmentFileHealth.OK
    }

    fun regionDecoderSupported(path: String): Boolean {
        if (!File(path).isFile) return false
        return runCatching {
            FileInputStream(path).use { stream ->
                BitmapRegionDecoder.newInstance(stream, false)?.recycle()
                true
            }
        }.getOrElse { false }
    }

    /** Validates, transcodes when needed, and writes the canonical attachment file. */
    fun normalizeInPlace(context: Context, source: File, target: File, declaredMime: String): NormalizedImage {
        if (!source.isFile || source.length() <= 0L) {
            throw AttachmentImageException("图片源文件缺失或为空：${source.absolutePath}")
        }
        val mime = declaredMime.lowercase()
        val transcode = needsTranscode(mime, source.absolutePath)
        val bitmap = decodeToBitmap(context, source) ?: throw AttachmentImageException("无法解码图片：${source.name}")
        val probe = LongImageTilePlanner.probe(bitmap.width, bitmap.height)
        val finalFile = if (transcode) {
            val jpegTarget = if (target.extension.equals("jpg", true) || target.extension.equals("jpeg", true)) {
                target
            } else {
                File(target.parentFile, "${target.nameWithoutExtension}.jpg")
            }
            writeJpeg(bitmap, jpegTarget)
            if (jpegTarget.absolutePath != target.absolutePath && target.exists()) target.delete()
            jpegTarget
        } else {
            if (source.absolutePath != target.absolutePath) {
                source.copyTo(target, overwrite = true)
            }
            target
        }
        bitmap.recycle()
        if (!finalFile.isFile || finalFile.length() <= 0L) {
            throw AttachmentImageException("归一化落盘失败：${finalFile.absolutePath}")
        }
        return NormalizedImage(
            file = finalFile,
            mime = if (transcode) "image/jpeg" else mime.ifBlank { "image/jpeg" },
            size = finalFile.length(),
            isLongImage = probe.isLongImage,
        )
    }

    fun generateThumbnail(source: File, thumbFile: File, isLongImage: Boolean) {
        thumbFile.parentFile?.mkdirs()
        val probe = LongImageTilePlanner.probeFile(source.absolutePath)
        if (!probe.valid) throw AttachmentImageException("缩略图探测失败：${source.absolutePath}")
        val bitmap = if (isLongImage || probe.isLongImage) {
            val plan = LongImageTilePlanner.thumbnailCropPlan(probe, THUMB_MAX_WIDTH)
                ?: throw AttachmentImageException("无法规划长图缩略图裁切")
            decodeRegion(source, plan.region, plan.inSampleSize)
        } else {
            val sample = LongImageTilePlanner.sampleSizeForMaxSide(probe.rawWidth, probe.rawHeight, THUMB_MAX_WIDTH)
            decodeFull(source, sample)
        } ?: throw AttachmentImageException("缩略图解码失败：${source.absolutePath}")
        val scaled = scaleToMaxWidth(bitmap, minOf(THUMB_MAX_WIDTH, LongImageTilePlanner.THUMB_MAX_SIDE))
        try {
            FileOutputStream(thumbFile).use { out ->
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                if (!scaled.compress(format, 90, out)) {
                    throw AttachmentImageException("缩略图写入失败：${thumbFile.absolutePath}")
                }
            }
        } finally {
            if (scaled !== bitmap) scaled.recycle()
            bitmap.recycle()
        }
    }

    fun ensureThumbnail(filesDir: File, attId: String, source: File, isLongImage: Boolean = false): File? {
        val thumb = AttachmentPaths.thumbFile(filesDir, attId)
        if (thumb.isFile && thumb.length() > 0L) return thumb
        return try {
            generateThumbnail(source, thumb, isLongImage)
            thumb
        } catch (error: AttachmentImageException) {
            Log.w(TAG, "${error.message ?: "缩略图补生成失败"} | attId=$attId bytes=${source.length()}", error)
            null
        }
    }

    private fun decodeToBitmap(context: Context, file: File): Bitmap? {
        val probe = LongImageTilePlanner.probeFile(file.absolutePath)
        val sample = when {
            !probe.valid -> 1
            probe.isLongImage -> LongImageTilePlanner.sampleSizeForMaxSide(
                probe.rawWidth, probe.rawHeight, LongImageTilePlanner.NORMAL_MAX_SIDE,
            )
            else -> 1
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            return runCatching {
                ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.isMutableRequired = true
                    val boundsSample = if (probe.valid) sample else LongImageTilePlanner.sampleSizeForMaxSide(
                        info.size.width, info.size.height, LongImageTilePlanner.NORMAL_MAX_SIDE,
                    )
                    decoder.setTargetSampleSize(boundsSample.coerceAtLeast(1))
                }
            }.onFailure {
                Log.w(TAG, "ImageDecoder 失败，回退 BitmapFactory：${file.absolutePath} bytes=${file.length()}", it)
            }.getOrNull() ?: decodeFull(file, sample)
        }
        return decodeFull(file, sample)
    }

    private fun writeJpeg(bitmap: Bitmap, target: File) {
        target.parentFile?.mkdirs()
        FileOutputStream(target).use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.JPEG, NORMALIZED_JPEG_QUALITY, out)) {
                throw AttachmentImageException("JPEG 转存失败：${target.absolutePath}")
            }
        }
    }

    private fun decodeFull(file: File, inSampleSize: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize.coerceAtLeast(1) }
        return BitmapFactory.decodeFile(file.absolutePath, options)
    }

    private fun decodeRegion(file: File, region: com.dspro.android.ui.ImageRegion, inSampleSize: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { this.inSampleSize = inSampleSize.coerceAtLeast(1) }
        return runCatching {
            FileInputStream(file).use { stream ->
                val decoder = BitmapRegionDecoder.newInstance(stream, false)
                    ?: throw AttachmentImageException("BitmapRegionDecoder 不可用：${file.name}")
                val rect = Rect(region.left, region.top, region.right, region.bottom)
                decoder.decodeRegion(rect, options).also { decoder.recycle() }
            }
        }.onFailure { Log.w(TAG, "区域解码失败：${file.absolutePath}", it) }.getOrNull()
    }

    private fun scaleToMaxWidth(bitmap: Bitmap, maxWidth: Int): Bitmap {
        if (bitmap.width <= maxWidth) return bitmap
        val height = (bitmap.height.toLong() * maxWidth / bitmap.width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, maxWidth, height, true)
    }
}