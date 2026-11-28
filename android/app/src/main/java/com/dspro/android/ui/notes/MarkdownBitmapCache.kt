package com.dspro.android.ui.notes

import android.graphics.Bitmap
import android.util.LruCache

internal class MarkdownBitmapCache(maxBytes: Int) : LruCache<String, Bitmap>(maxBytes) {
    override fun sizeOf(key: String, value: Bitmap): Int = value.allocationByteCount

    companion object {
        fun forEditor(): MarkdownBitmapCache = MarkdownBitmapCache(16 * 1024 * 1024)
    }
}

