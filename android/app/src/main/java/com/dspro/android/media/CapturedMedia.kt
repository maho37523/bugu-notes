package com.dspro.android.media

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract.Document
import android.system.Os
import com.dspro.android.media.asr.TranscriptFingerprint
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

internal class CapturedMedia(private val context: Context) {
    private val directory = File(context.filesDir, "chaos-media")

    fun retainPermission(uri: Uri): Boolean = uri.scheme == "content" && runCatching {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }.isSuccess

    fun kind(uri: Uri, mime: String?): String? {
        if (uri.scheme != "content") return null
        val type = mime?.takeUnless { it == "*/*" } ?: runCatching { context.contentResolver.getType(uri) }.getOrNull()
        return when {
            type?.startsWith("image/") == true -> "IMAGE"
            type?.startsWith("video/") == true -> "VIDEO"
            type?.startsWith("audio/") == true -> "AUDIO"
            else -> null
        }
    }

    suspend fun copy(id: String, uri: Uri): String = withContext(Dispatchers.IO) {
        check(directory.mkdirs() || directory.isDirectory)
        val file = File(directory, "$id.media")
        try {
            val input = checkNotNull(context.contentResolver.openInputStream(uri)) { "无法读取分享媒体" }
            input.use {
                file.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val size = input.read(buffer)
                        if (size < 0) break
                        output.write(buffer, 0, size)
                    }
                }
            }
            check(file.length() > 0) { "媒体为空" }
            Uri.fromFile(file).toString()
        } catch (error: Exception) {
            file.delete()
            throw error
        }
    }

    fun uri(value: String): Uri = Uri.parse(value).also {
        require(it.scheme == "content" || (it.scheme == "file" && privateFile(it) != null))
    }

    fun transcriptFingerprint(source: String): String? = runCatching {
        val uri = uri(source)
        privateFile(uri)?.let { return@runCatching TranscriptFingerprint.local(it) }
        val resolver = context.contentResolver
        val modified = runCatching {
            resolver.query(uri, arrayOf(Document.COLUMN_LAST_MODIFIED), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getLong(0) else null
            }
        }.getOrNull()
        resolver.openAssetFileDescriptor(uri, "r")?.use { asset ->
            val lastModified = modified ?: Os.fstat(asset.fileDescriptor).st_mtime * 1000
            asset.createInputStream().use { stream ->
                val length = asset.declaredLength.takeIf { it >= 0 } ?: stream.channel.size() - asset.startOffset
                TranscriptFingerprint.local(stream.channel, asset.startOffset, length, lastModified)
            }
        }
    }.getOrNull()

    fun viewingUri(value: String): Uri {
        val local = uri(value)
        val file = privateFile(local) ?: return local
        return FileProvider.getUriForFile(context, "${context.packageName}.attachments", file)
    }

    fun dropCopy(value: String) { privateFile(Uri.parse(value))?.delete() }

    private fun privateFile(uri: Uri): File? = uri.takeIf { it.scheme == "file" }?.path?.let(::File)?.canonicalFile
        ?.takeIf { it.parentFile == directory.canonicalFile && it.name.endsWith(".media") }

    fun preview(path: String?): File? {
        val file = path?.let(::File)?.canonicalFile ?: return null
        val roots = listOf(File(context.filesDir, "collages"), File(context.filesDir, "attachments"))
        return file.takeIf { it.isFile && roots.any { root -> file.toPath().startsWith(root.canonicalFile.toPath()) } }
    }

    suspend fun imagePreview(uri: Uri): String = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        check(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取图片" }
        val options = BitmapFactory.Options()
        while (maxOf(bounds.outWidth, bounds.outHeight) / options.inSampleSize.coerceAtLeast(1) > 1024) {
            options.inSampleSize = maxOf(1, options.inSampleSize) * 2
        }
        val bitmap = requireNotNull(resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) })
        try { writePreview(context, bitmap).absolutePath } finally { bitmap.recycle() }
    }

    suspend fun videoDuration(source: String): Long? = withContext(Dispatchers.IO) {
        runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri(source))
                retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            } finally { retriever.release() }
        }.getOrNull()
    }
}
