package com.dspro.android.data.notes

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.dspro.android.media.NativePdfExtractor
import java.io.File
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal data class ChatAttachment(val name: String, val mime: String, val path: String, val text: String? = null)

/** Copies are private and immutable. Only a successful draft transaction transfers ownership. */
internal class ChatAttachmentFiles(private val context: Context, private val notes: NotesRepository) {
    suspend fun import(uri: Uri, isCurrent: () -> Boolean, accept: suspend (ChatAttachment) -> Boolean) =
        AttachmentTransfers.admission.withLock {
            val id = UUID.randomUUID().toString()
            val filesDir = context.filesDir
            val root = AttachmentPaths.attachmentsRoot(filesDir)
            var staging: File? = null
            var target: File? = null
            var accepted = false
            try {
                if (!isCurrent()) return@withLock
                val item = withContext(Dispatchers.IO) {
                    check(root.mkdirs() || root.isDirectory)
                    val resolver = context.contentResolver
                    var name = "附件"
                    var declaredSize: Long? = null
                    resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                        if (cursor.moveToFirst()) {
                            val n = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                            val s = cursor.getColumnIndex(OpenableColumns.SIZE)
                            if (n >= 0) name = cursor.getString(n)?.take(240) ?: name
                            if (s >= 0 && !cursor.isNull(s)) declaredSize = cursor.getLong(s).takeIf { it >= 0 }
                        }
                    }
                    val allowance = notes.attachmentImportAllowance()
                    require(declaredSize == null || declaredSize!! <= allowance) { "附件超过可用备份容量（单文件最多 25 MiB）" }
                    val mime = resolver.getType(uri) ?: "application/octet-stream"
                    val ext = AttachmentPaths.extensionFromName(name, mime)
                    target = AttachmentPaths.canonicalTarget(filesDir, id, ext)
                    staging = File(root, "$id.ingest")
                    copyAttachment(checkNotNull(resolver.openInputStream(uri)) { "无法打开附件" }, staging!!, allowance, isCurrent)
                    ensureActive()
                    if (!isCurrent()) throw kotlinx.coroutines.CancellationException("附件选择已失效")
                    val final = if (AttachmentImageIngest.isImageMime(mime)) {
                        val normalized = AttachmentImageIngest.normalizeInPlace(context, staging!!, target!!, mime)
                        AttachmentImageIngest.generateThumbnail(normalized.file, AttachmentPaths.thumbFile(filesDir, id), normalized.isLongImage)
                        staging!!.delete()
                        staging = null
                        normalized.file to normalized.mime
                    } else {
                        if (staging!!.absolutePath != target!!.absolutePath) {
                            staging!!.copyTo(target!!, overwrite = true)
                            staging!!.delete()
                            staging = null
                        }
                        target!! to mime
                    }
                    val text = when {
                        final.second.startsWith("text/") || final.second == "application/json" -> readAttachmentText(final.first)
                        final.second == "application/pdf" -> extractPdf(final.first)
                        final.second.startsWith("image/") -> null
                        else -> error("此文件类型不能作为对话资料，请选择文本、PDF 或图片")
                    }
                    require(final.second.startsWith("image/") || !text.isNullOrBlank()) { "未提取到可用文字；原附件保留，请选择有文字的文件" }
                    ChatAttachment(name, final.second, final.first.absolutePath, text)
                }
                coroutineContext.ensureActive()
                withContext(NonCancellable) {
                    if (isCurrent()) accepted = accept(item)
                }
            } finally {
                // A committed draft may outlive the screen. Never delete its accepted file.
                if (!accepted) withContext(NonCancellable + Dispatchers.IO) {
                    staging?.delete()
                    target?.delete()
                    AttachmentPaths.thumbFile(filesDir, id).delete()
                }
            }
        }

    private fun extractPdf(file: File): String {
        val raw = NativePdfExtractor(context.applicationContext).extractText(file)
        if (raw.isEmpty()) return raw
        val capped = raw.take(12_000)
        return if (capped.isNotEmpty() && Character.isHighSurrogate(capped.last())) capped.dropLast(1) else capped
    }
}
