package com.dspro.android.data.notes

import java.io.File

/** Stable on-disk layout: `attachments/<id>.<ext>` and `thumbs/<id>.webp`. */
internal object AttachmentPaths {
    const val ATTACHMENTS_DIR = "attachments"
    const val THUMBS_DIR = "thumbs"
    const val THUMB_SUFFIX = ".webp"

    private val legacyNoteBin = Regex("""^note-([0-9a-fA-F-]{36})\.bin$""")
    private val legacyChatBin = Regex("""^chat-([0-9a-fA-F-]{36})\.bin$""")

    fun attachmentsRoot(filesDir: File): File = File(filesDir, ATTACHMENTS_DIR)
    fun thumbsRoot(filesDir: File): File = File(filesDir, THUMBS_DIR)

    fun thumbFile(filesDir: File, attId: String): File = File(thumbsRoot(filesDir), "$attId$THUMB_SUFFIX")

    fun canonicalTarget(filesDir: File, attId: String, extension: String): File {
        val ext = extension.trimStart('.').ifBlank { "bin" }
        return File(attachmentsRoot(filesDir), "$attId.$ext")
    }

    fun extensionFromName(name: String, mime: String): String {
        val fromName = name.substringAfterLast('.', "").lowercase().takeIf { it.length in 2..8 && it.all { ch -> ch.isLetterOrDigit() } }
        if (fromName != null) return fromName
        return when {
            mime == "image/jpeg" -> "jpg"
            mime == "image/png" -> "png"
            mime == "image/webp" -> "webp"
            mime == "image/gif" -> "gif"
            mime == "image/heic" || mime == "image/heif" -> "heic"
            mime == "image/avif" -> "avif"
            mime.startsWith("image/") -> "jpg"
            mime == "application/pdf" -> "pdf"
            mime.startsWith("text/") -> "txt"
            else -> "bin"
        }
    }

    /** Resolves a committed attachment copy under the private attachments root. */
    fun resolveOwnedFile(filesDir: File, row: AttachmentEntity): File? =
        resolveOwnedFile(filesDir, row.id, row.localPath)

    fun resolveOwnedFile(filesDir: File, attId: String, localPath: String?): File? {
        val root = attachmentsRoot(filesDir).canonicalFile
        if (!localPath.isNullOrBlank()) {
            val stored = File(localPath).canonicalFile
            if (stored.path.startsWith(root.path + File.separator) && stored.isFile && stored.length() > 0L) {
                return stored
            }
        }
        val candidates = mutableListOf<File>()
        listOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bin").forEach { ext ->
            candidates += File(root, "$attId.$ext")
        }
        candidates += File(root, "note-$attId.bin")
        candidates += legacyCandidates(root, attId)
        return candidates.firstOrNull { it.isFile && it.length() > 0L }
    }

    private fun legacyCandidates(root: File, attId: String): List<File> {
        if (!root.isDirectory) return emptyList()
        return root.listFiles().orEmpty().mapNotNull { file ->
            val name = file.name
            when {
                legacyNoteBin.matches(name) && legacyNoteBin.matchEntire(name)?.groupValues?.get(1) == attId -> file
                legacyChatBin.matches(name) -> file.takeIf { it.name.contains(attId) }
                name.startsWith("$attId.") -> file
                else -> null
            }
        }
    }

    fun describeMissing(filesDir: File, row: AttachmentEntity): String {
        val path = row.localPath.orEmpty()
        return when {
            path.isBlank() -> "缺少 localPath（附件 ${row.id}）"
            path.startsWith("content://") -> "仍引用外部 content URI，未落盘私有目录"
            else -> {
                val file = File(path)
                when {
                    !file.exists() -> "物理文件不存在：$path"
                    file.length() <= 0L -> "物理文件为空：$path"
                    else -> "无法解码或生成缩略图：$path"
                }
            }
        }
    }
}

internal enum class AttachmentFileHealth {
    OK,
    MISSING,
    EMPTY,
    UNREADABLE,
}

internal fun probeAttachmentFile(file: File?): AttachmentFileHealth {
    if (file == null) return AttachmentFileHealth.MISSING
    if (!file.isFile) return AttachmentFileHealth.MISSING
    if (file.length() <= 0L) return AttachmentFileHealth.EMPTY
    return runCatching {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth > 0 && bounds.outHeight > 0) AttachmentFileHealth.OK else AttachmentFileHealth.UNREADABLE
    }.getOrElse { AttachmentFileHealth.UNREADABLE }
}