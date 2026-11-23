package com.dspro.android.data.notes

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.coroutineContext

/** All imports are private copies. Removing Markdown references does not delete any file. */
class NoteAttachmentFiles(private val context: Context, private val repository: NotesRepository) {
    private val filesDir get() = context.filesDir
    suspend fun import(noteId: String, uri: Uri): AttachmentEntity =
        checkNotNull(importIfCurrent(noteId, uri, isCurrent = { true }, accept = { true }))

    /** The caller accepts the registered copy synchronously with its document edit. */
    internal suspend fun importIfCurrent(
        noteId: String,
        uri: Uri,
        isCurrent: () -> Boolean,
        accept: (AttachmentEntity) -> Boolean,
    ): AttachmentEntity? = AttachmentTransfers.admission.withLock {
        importLocked(noteId, uri, isCurrent, accept)
    }

    private suspend fun importLocked(noteId: String, uri: Uri, isCurrent: () -> Boolean, accept: (AttachmentEntity) -> Boolean): AttachmentEntity? {
        if (!isCurrent()) return null
        val id = UUID.randomUUID().toString()
        val root = AttachmentPaths.attachmentsRoot(filesDir)
        var registered: AttachmentEntity? = null
        var accepted = false
        var staging: File? = null
        try {
            val row = withContext(Dispatchers.IO) {
                check(root.mkdirs() || root.isDirectory)
                val resolver = context.contentResolver
                var name = "附件"
                var declaredSize: Long? = null
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
                    if (it.moveToFirst()) {
                        val nameIndex = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = it.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIndex >= 0) name = it.getString(nameIndex)?.take(240) ?: name
                        if (sizeIndex >= 0 && !it.isNull(sizeIndex)) declaredSize = it.getLong(sizeIndex).takeIf { size -> size >= 0 }
                    }
                }
                val mime = resolver.getType(uri) ?: "application/octet-stream"
                val ext = AttachmentPaths.extensionFromName(name, mime)
                val target = AttachmentPaths.canonicalTarget(filesDir, id, ext)
                staging = File(root, "$id.ingest")
                val allowance = repository.attachmentImportAllowance()
                require(declaredSize == null || declaredSize!! <= allowance) { "附件超过可用备份容量（单文件最多 25 MiB）" }
                copyAttachment(checkNotNull(resolver.openInputStream(uri)) { "无法读取附件" }, staging!!, allowance, isCurrent)
                val (finalFile, finalMime, finalSize) = if (AttachmentImageIngest.isImageMime(mime)) {
                    try {
                        val normalized = AttachmentImageIngest.normalizeInPlace(context, staging!!, target, mime)
                        AttachmentImageIngest.generateThumbnail(
                            normalized.file,
                            AttachmentPaths.thumbFile(filesDir, id),
                            normalized.isLongImage,
                        )
                        Triple(normalized.file, normalized.mime, normalized.size)
                    } catch (error: AttachmentImageException) {
                        Log.e("NoteAttachmentFiles", "图片归一化失败：${error.message}", error)
                        throw error
                    } finally {
                        staging?.delete()
                        staging = null
                    }
                } else {
                    if (staging!!.absolutePath != target.absolutePath) {
                        staging!!.copyTo(target, overwrite = true)
                        staging!!.delete()
                        staging = null
                    }
                    Triple(target, mime, target.length())
                }
                AttachmentEntity(
                    id, "note", noteId, name, finalMime, finalFile.absolutePath, finalSize,
                    createdAt = System.currentTimeMillis(),
                )
            }
            if (!isCurrent()) return null
            coroutineContext.ensureActive()
            // Record a committed row before cancellation can return control to the caller.
            withContext(NonCancellable) {
                repository.addNoteAttachment(row)
                registered = row
            }
            coroutineContext.ensureActive()
            if (!isCurrent() || !accept(row)) return null
            accepted = true
            return row
        } catch (_: AttachmentOperationExpired) {
            return null
        } finally {
            if (!accepted) withContext(NonCancellable + Dispatchers.IO) {
                staging?.delete()
                val row = registered
                if (row == null || repository.discardPendingNoteAttachment(row)) {
                    AttachmentPaths.resolveOwnedFile(filesDir, id, row?.localPath)?.delete()
                    AttachmentPaths.thumbFile(filesDir, id).delete()
                }
            }
        }
    }

    fun file(row: AttachmentEntity): File {
        val resolved = AttachmentPaths.resolveOwnedFile(filesDir, row)
            ?: throw IllegalStateException(AttachmentPaths.describeMissing(filesDir, row))
        val root = AttachmentPaths.attachmentsRoot(filesDir).canonicalFile
        require(resolved.canonicalFile.path.startsWith(root.path + File.separator)) { "附件副本不在私有目录" }
        return resolved
    }

    fun previewBitmapPath(row: AttachmentEntity): String? {
        if (!row.mime.startsWith("image/")) return null
        val source = runCatching { file(row) }.getOrNull() ?: return null
        val thumb = AttachmentPaths.thumbFile(filesDir, row.id)
        if (thumb.isFile && thumb.length() > 0L) return thumb.absolutePath
        return AttachmentImageIngest.ensureThumbnail(filesDir, row.id, source)?.absolutePath ?: source.absolutePath
    }

    suspend fun exportFile(row: AttachmentEntity, uri: Uri) = withContext(Dispatchers.IO) {
        val source = file(row)
        checkNotNull(context.contentResolver.openOutputStream(uri)).use { output -> source.inputStream().use { it.copyTo(output) } }
    }

    /** A portable Markdown bundle includes all note-owned copies, including version references. */
    suspend fun export(noteId: String, markdown: String, uri: Uri) = withContext(Dispatchers.IO) {
        val rows = repository.noteAttachments(noteId).first()
        val paths = rows.associate { it.id to "attachments/${it.id}/${safeName(it.name)}" }
        val rewritten = NoteAttachmentMarkdown.rewrite(markdown) { reference ->
            val path = paths[reference.id] ?: error("正文中有无法导出的附件引用")
            reference.markdown(Uri.encode(path, "/"))
        }
        // Validate every file before opening the destination.
        rows.forEach { file(it) }
        checkNotNull(context.contentResolver.openOutputStream(uri)).use { output ->
            ZipOutputStream(output).use { zip ->
                zip.putNextEntry(ZipEntry("note.md")); zip.write(rewritten.toByteArray(Charsets.UTF_8)); zip.closeEntry()
                rows.forEach { row ->
                    zip.putNextEntry(ZipEntry(paths.getValue(row.id)))
                    file(row).inputStream().use { it.copyTo(zip) }; zip.closeEntry()
                }
            }
        }
    }
    companion object {
        fun safeName(value: String): String = value.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(160).ifBlank { "附件" }
        fun reference(row: AttachmentEntity): String = "${if (row.mime.startsWith("image/")) "!" else ""}[${row.name.replace("\\", "\\\\").replace("[", "\\[").replace("]", "\\]").replace("{bugu-width=", "\\{bugu-width=").replace("\n", " ") }](attachment:${row.id})"
    }
}
