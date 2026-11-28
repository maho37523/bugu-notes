package com.dspro.android.data.notes

import android.graphics.Bitmap
import android.util.Log
import com.dspro.android.ui.ImageDecodeFailure
import com.dspro.android.ui.LocalImageDecode
import com.dspro.android.ui.LongImageTilePlanner
import java.io.File

internal enum class AttachmentImageFailureCode {
    ID_NOT_FOUND,
    FILE_MISSING,
    FILE_EMPTY,
    PROBE_INVALID,
    DECODE_ERROR,
    REGION_UNSUPPORTED,
}

internal object AttachmentImage {
    const val TAG = "AttachmentImage"

    fun logDecodeFailure(path: String, reason: String, error: Throwable? = null) {
        val file = File(path)
        Log.w(
            TAG,
            "$reason | path=$path exists=${file.isFile} bytes=${if (file.isFile) file.length() else -1}",
            error,
        )
    }

    fun failureFromDecode(decode: ImageDecodeFailure?): AttachmentImageFailureCode = when (decode) {
        ImageDecodeFailure.MISSING -> AttachmentImageFailureCode.FILE_MISSING
        ImageDecodeFailure.EMPTY -> AttachmentImageFailureCode.FILE_EMPTY
        ImageDecodeFailure.UNREADABLE -> AttachmentImageFailureCode.DECODE_ERROR
        ImageDecodeFailure.REGION_UNSUPPORTED -> AttachmentImageFailureCode.REGION_UNSUPPORTED
        null -> AttachmentImageFailureCode.DECODE_ERROR
    }

    fun resolveSourcePath(files: NoteAttachmentFiles, row: AttachmentEntity): String? = try {
        val preview = files.previewBitmapPath(row)
        preview ?: files.file(row).absolutePath
    } catch (error: IllegalStateException) {
        logDecodeFailure(row.localPath, "FILE_MISSING: ${error.message}", error)
        null
    }

    fun probeLogicalSize(files: NoteAttachmentFiles, row: AttachmentEntity): Pair<Int, Int>? =
        runCatching {
            val path = files.file(row).absolutePath
            val probe = LongImageTilePlanner.probeFile(path)
            if (!probe.valid) {
                logDecodeFailure(path, "PROBE_INVALID")
                null
            } else {
                probe.logical.width to probe.logical.height
            }
        }.getOrElse {
            logDecodeFailure(row.localPath, "PROBE_INVALID: ${it.message}", it)
            null
        }

    fun decodeBitmap(files: NoteAttachmentFiles, row: AttachmentEntity, maxSide: Int): Pair<Bitmap?, AttachmentImageFailureCode?> {
        val path = resolveSourcePath(files, row) ?: return null to AttachmentImageFailureCode.FILE_MISSING
        val result = LocalImageDecode.decodeWithReason(path, maxSide)
        val bitmap = result.image?.bitmap
        if (bitmap != null) return bitmap to null
        val code = failureFromDecode(result.failure)
        logDecodeFailure(path, "DECODE_ERROR: $code", null)
        return null to code
    }

    fun unavailableLabel(loading: Boolean, code: AttachmentImageFailureCode?): String = when {
        loading -> "图片正在加载…"
        else -> "图片不可用"
    }

    fun debugDetail(code: AttachmentImageFailureCode?, extra: String? = null): String? {
        if (code == null || !debuggableBuild()) return null
        val base = when (code) {
            AttachmentImageFailureCode.ID_NOT_FOUND -> "ID_NOT_FOUND"
            AttachmentImageFailureCode.FILE_MISSING -> "FILE_MISSING"
            AttachmentImageFailureCode.FILE_EMPTY -> "FILE_EMPTY"
            AttachmentImageFailureCode.PROBE_INVALID -> "PROBE_INVALID"
            AttachmentImageFailureCode.DECODE_ERROR -> "DECODE_ERROR"
            AttachmentImageFailureCode.REGION_UNSUPPORTED -> "REGION_UNSUPPORTED"
        }
        return if (extra.isNullOrBlank()) base else "$base: $extra"
    }

    private fun debuggableBuild(): Boolean = runCatching {
        Class.forName("com.dspro.android.BuildConfig").getField("DEBUG").getBoolean(null)
    }.getOrDefault(false)

    fun defaultAspectRatio(dimensions: Pair<Int, Int>?): Float =
        dimensions?.let { it.first.toFloat() / it.second.coerceAtLeast(1) } ?: (4f / 3f)

    fun aspectRatio(dimensions: Pair<Int, Int>?, bitmap: Bitmap?): Float {
        if (dimensions != null) return dimensions.first.toFloat() / dimensions.second.coerceAtLeast(1)
        if (bitmap != null) return bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)
        return defaultAspectRatio(null)
    }
}