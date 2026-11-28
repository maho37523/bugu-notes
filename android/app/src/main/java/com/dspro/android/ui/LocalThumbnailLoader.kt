package com.dspro.android.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import com.dspro.android.data.notes.AttachmentPaths
import com.dspro.android.data.notes.probeAttachmentFile
import com.dspro.android.data.notes.AttachmentFileHealth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal object LocalThumbnailLoader {
    private const val WIDTH = 400
    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }

    suspend fun load(path: String): Bitmap? = withContext(Dispatchers.IO) {
        val file = File(path)
        val stamp = file.lastModified()
        if (stamp == 0L || !file.isFile) return@withContext null
        val key = "$path:$stamp"
        cache.get(key)?.let { return@withContext it }
        val decoded = when {
            file.parentFile?.name == AttachmentPaths.THUMBS_DIR -> decodeThumbFile(file)
            else -> LocalImageDecode.decodeForThumbnail(path)?.bitmap
        } ?: return@withContext null
        val resized = if (decoded.width > WIDTH) {
            Bitmap.createScaledBitmap(decoded, WIDTH,
                (decoded.height.toLong() * WIDTH / decoded.width).toInt().coerceAtLeast(1), true)
                .also { if (it !== decoded) decoded.recycle() }
        } else decoded
        cache.put(key, resized)
        resized
    }

    private fun decodeThumbFile(file: File): Bitmap? {
        when (probeAttachmentFile(file)) {
            AttachmentFileHealth.MISSING, AttachmentFileHealth.EMPTY -> return null
            AttachmentFileHealth.UNREADABLE, AttachmentFileHealth.OK -> Unit
        }
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val edge = maxOf(bounds.outWidth, bounds.outHeight)
        if (edge <= 0) return null
        var sample = 1
        while (edge / sample > WIDTH * 2) sample *= 2
        return BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    fun isLongImage(path: String): Boolean {
        val file = File(path)
        if (!file.isFile) return false
        if (file.parentFile?.name == AttachmentPaths.THUMBS_DIR) return false
        return LongImageTilePlanner.probeFile(path).isLongImage
    }
}

@Composable
internal fun localThumbnail(path: String?): State<Bitmap?> {
    val thumbnail = remember(path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(path) {
        if (path != null) thumbnail.value = LocalThumbnailLoader.load(path)
    }
    return thumbnail
}