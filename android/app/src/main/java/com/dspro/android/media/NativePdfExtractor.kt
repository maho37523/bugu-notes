package com.dspro.android.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import kotlin.math.min

/** Android-facing PDF text extraction with stream parser first, PdfRenderer visual fallback hints. */
internal class NativePdfExtractor(private val context: Context) {
    private val tag = "NativePdfExtractor"

    fun extractText(file: File, maxChars: Int = 12_000, maxPages: Int = PdfStreamTextParser.MAX_PAGE_SCAN): String {
        val bytes = runCatching { file.readBytes() }.getOrElse {
            Log.w(tag, "read_failed path=${file.absolutePath}")
            return degradedUserMessage("read_failed")
        }
        val parsed = PdfStreamTextParser.extract(bytes, maxChars)
        if (parsed.text.isNotBlank() && parsed.readable) {
            return parsed.text
        }
        if (parsed.text.isNotBlank() && PdfStreamTextParser.readability(parsed.text) >= 0.2) {
            return parsed.text
        }
        val fallback = renderPreviewHint(file, maxPages)
        return when {
            parsed.text.isNotBlank() -> parsed.text + fallback
            fallback.isNotBlank() -> fallback
            else -> degradedUserMessage(parsed.reason ?: "unreadable")
        }
    }

    private fun renderPreviewHint(file: File, maxPages: Int): String {
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null
        return try {
            pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)
            val pages = min(renderer.pageCount, maxPages.coerceAtMost(3))
            if (pages <= 0) return ""
            val rendered = mutableListOf<File>()
            for (index in 0 until pages) {
                val page = renderer.openPage(index)
                try {
                    val width = min(page.width, 1280)
                    val height = min(page.height, 1280)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val out = File(context.cacheDir, "pdf-preview-${file.nameWithoutExtension}-$index.jpg")
                        FileOutputStream(out).use { stream ->
                            bitmap.compress(Bitmap.CompressFormat.JPEG, 72, stream)
                        }
                        rendered.add(out)
                    } finally {
                        bitmap.recycle()
                    }
                } finally {
                    page.close()
                }
            }
            if (rendered.isEmpty()) "" else "\n\n[此 PDF 主要为扫描图片，已渲染前 ${rendered.size} 页供视觉识别，本地文本提取不足。]"
        } catch (error: Exception) {
            Log.w(tag, "renderer_failed path=${file.absolutePath} error=${error.message}")
            ""
        } finally {
            try {
                renderer?.close()
            } catch (error: Exception) {
                Log.w(tag, "renderer_close_failed ${error.message}")
            }
            try {
                pfd?.close()
            } catch (error: Exception) {
                Log.w(tag, "pfd_close_failed ${error.message}")
            }
        }
    }

    private fun degradedUserMessage(code: String): String =
        when (code) {
            "not_pdf" -> ""
            "file_too_large" -> ""
            else -> ""
        }
}